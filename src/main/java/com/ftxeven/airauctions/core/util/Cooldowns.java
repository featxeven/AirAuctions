package com.ftxeven.airauctions.core.util;

import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// when each key was last started, on a clock that changes to the system time don't move
public final class Cooldowns<K> {

    private final Map<K, Long> startedAt = new ConcurrentHashMap<>();

    public void start(K key) {
        startedAt.put(key, System.nanoTime());
    }

    // starts it unless it is still running: the seconds left when it is, otherwise 0
    public double checkAndStart(K key,
                                double seconds) {
        if (seconds <= 0) {
            return 0;
        }

        long now = System.nanoTime();
        double[] left = {0};

        startedAt.compute(key, (k, last) -> {
            left[0] = secondsLeft(last, seconds, now);
            return left[0] > 0 ? last : Long.valueOf(now);
        });

        return left[0];
    }

    public double remainingSeconds(K key,
                                   double seconds) {
        return secondsLeft(startedAt.get(key), seconds, System.nanoTime());
    }

    public void clear(K key) {
        startedAt.remove(key);
    }

    public void mergeFrom(Cooldowns<K> other) {
        startedAt.putAll(other.startedAt);
    }

    private static double secondsLeft(@Nullable Long start,
                                      double seconds,
                                      long now) {
        return start == null ? 0 : Math.max(0, seconds - (now - start) / 1e9);
    }
}