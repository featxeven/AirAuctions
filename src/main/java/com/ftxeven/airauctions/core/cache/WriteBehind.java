package com.ftxeven.airauctions.core.cache;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

// runs writes on a thread of its own. A key holds one pending write, so only the latest one runs.
// A failed write is tried again on a later flush
public final class WriteBehind implements AutoCloseable {

    @FunctionalInterface
    public interface Write {

        void execute() throws Exception;
    }

    // a ready-made key for one field of one owner
    public record Field(Object owner, String name) {
    }

    private record Pending(Write write, int attempts) {
    }

    private static final long FLUSH_INTERVAL_MILLIS = 200;
    private static final long FLUSH_TIMEOUT_SECONDS = 30;
    private static final long LOG_THROTTLE_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final int MAX_ATTEMPTS = 3;

    private final Logger logger;
    private final ScheduledThreadPoolExecutor io;
    private final Queue<Object> queue = new ConcurrentLinkedQueue<>();
    private final Map<Object, Pending> pending = new ConcurrentHashMap<>();

    private volatile boolean closed;
    private volatile long lastFailureLog = System.nanoTime() - LOG_THROTTLE_NANOS;

    public WriteBehind(String threadName,
                       Logger logger) {
        this.logger = logger;
        this.io = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().name(threadName).daemon().factory());

        io.scheduleWithFixedDelay(
                this::drainQuietly,
                FLUSH_INTERVAL_MILLIS,
                FLUSH_INTERVAL_MILLIS,
                TimeUnit.MILLISECONDS);
    }

    // replaces the write still waiting under 'key', if there is one
    public void submit(Object key,
                       Write write) {
        if (closed) {
            executeNow(write);
            return;
        }

        if (pending.put(key, new Pending(write, 0)) == null) {
            queue.add(key);
        }
    }

    // a write that never replaces another
    public void append(Write write) {
        submit(new Object(), write);
    }

    // blocks until everything queued now has been attempted
    public void flush() {
        if (io.isShutdown()) {
            return;
        }

        try {
            io.submit(this::drain).get(FLUSH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            logger.log(Level.WARNING, "Could not flush pending writes", e);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }

        flush();
        closed = true;
        io.shutdownNow();

        // retries and whatever arrived meanwhile, on this thread
        while (!queue.isEmpty()) {
            drain();
        }
    }

    // Internals

    // one pass over what is queued now: what fails or arrives meanwhile waits for the next one
    private void drain() {
        for (int left = queue.size(); left > 0; left--) {
            Object key = queue.poll();
            Pending next = key != null ? pending.remove(key) : null;

            if (next == null) {
                continue;
            }

            try {
                next.write().execute();
            } catch (Exception e) {
                retry(key, next, e);
            }
        }
    }

    private void drainQuietly() {
        try {
            drain();
        } catch (Throwable t) {
            logger.log(Level.SEVERE, "Write-behind drain crashed", t);
        }
    }

    private void retry(Object key,
                       Pending failed,
                       Exception cause) {
        int attempts = failed.attempts() + 1;

        if (attempts >= MAX_ATTEMPTS) {
            logger.log(Level.SEVERE, "Giving up on a pending write after " + MAX_ATTEMPTS
                    + " attempts, the change is lost", cause);
            return;
        }

        if (System.nanoTime() - lastFailureLog >= LOG_THROTTLE_NANOS) {
            lastFailureLog = System.nanoTime();
            logger.log(Level.SEVERE, "A pending write failed, retrying on the next flush", cause);
        }

        // a newer write for the key wins over the one that failed
        if (pending.putIfAbsent(key, new Pending(failed.write(), attempts)) == null) {
            queue.add(key);
        }
    }

    private void executeNow(Write write) {
        try {
            write.execute();
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Could not persist a write submitted after shutdown", e);
        }
    }
}