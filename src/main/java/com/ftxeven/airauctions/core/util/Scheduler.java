package com.ftxeven.airauctions.core.util;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

// the Paper and Folia schedulers, for the plugin this is compiled into. Once it is disabled nothing can be scheduled:
// one-off tasks run on the spot and timers don't start. Null means no task was scheduled
public final class Scheduler {

    private static final Plugin PLUGIN = JavaPlugin.getProvidingPlugin(Scheduler.class);

    private Scheduler() {
    }

    // Global

    public static @Nullable ScheduledTask runGlobal(Runnable task) {
        return once(task, () -> Bukkit.getGlobalRegionScheduler().run(PLUGIN, t -> task.run()));
    }

    public static @Nullable ScheduledTask runGlobalLater(Runnable task,
                                                         long delayTicks) {
        return once(task, () -> Bukkit.getGlobalRegionScheduler()
                .runDelayed(PLUGIN, t -> task.run(), atLeastOne(delayTicks)));
    }

    public static @Nullable ScheduledTask runGlobalTimer(Runnable task,
                                                         long delayTicks,
                                                         long periodTicks) {
        return timer(() -> Bukkit.getGlobalRegionScheduler()
                .runAtFixedRate(PLUGIN, t -> task.run(), atLeastOne(delayTicks), atLeastOne(periodTicks)));
    }

    public static void cancelGlobal() {
        Bukkit.getGlobalRegionScheduler().cancelTasks(PLUGIN);
    }

    // Async

    public static @Nullable ScheduledTask runAsync(Runnable task) {
        return once(task, () -> Bukkit.getAsyncScheduler().runNow(PLUGIN, t -> task.run()));
    }

    public static @Nullable ScheduledTask runAsyncLater(Runnable task,
                                                        long delay,
                                                        TimeUnit unit) {
        return once(task, () -> Bukkit.getAsyncScheduler().runDelayed(PLUGIN, t -> task.run(), delay, unit));
    }

    public static @Nullable ScheduledTask runAsyncTimer(Runnable task,
                                                        long delay,
                                                        long period,
                                                        TimeUnit unit) {
        return timer(() -> Bukkit.getAsyncScheduler()
                .runAtFixedRate(PLUGIN, t -> task.run(), atLeastOne(delay), atLeastOne(period), unit));
    }

    public static void cancelAsync() {
        Bukkit.getAsyncScheduler().cancelTasks(PLUGIN);
    }

    // Region

    public static @Nullable ScheduledTask runRegion(Location location,
                                                    Runnable task) {
        return once(task, () -> Bukkit.getRegionScheduler().run(PLUGIN, location, t -> task.run()));
    }

    public static @Nullable ScheduledTask runRegionLater(Location location,
                                                         Runnable task,
                                                         long delayTicks) {
        return once(task, () -> Bukkit.getRegionScheduler()
                .runDelayed(PLUGIN, location, t -> task.run(), atLeastOne(delayTicks)));
    }

    public static @Nullable ScheduledTask runRegionTimer(Location location,
                                                         Runnable task,
                                                         long delayTicks,
                                                         long periodTicks) {
        return timer(() -> Bukkit.getRegionScheduler().runAtFixedRate(
                PLUGIN, location, t -> task.run(), atLeastOne(delayTicks), atLeastOne(periodTicks)));
    }

    // Entity: follows it between regions. 'retired' runs instead when it is removed first

    public static @Nullable ScheduledTask runEntity(Entity entity,
                                                    Runnable task) {
        return runEntity(entity, task, null);
    }

    public static @Nullable ScheduledTask runEntity(Entity entity,
                                                    Runnable task,
                                                    @Nullable Runnable retired) {
        return once(task, () -> entity.getScheduler().run(PLUGIN, t -> task.run(), retired));
    }

    public static @Nullable ScheduledTask runEntityLater(Entity entity,
                                                         Runnable task,
                                                         long delayTicks) {
        return runEntityLater(entity, task, null, delayTicks);
    }

    public static @Nullable ScheduledTask runEntityLater(Entity entity,
                                                         Runnable task,
                                                         @Nullable Runnable retired,
                                                         long delayTicks) {
        return once(task, () -> entity.getScheduler()
                .runDelayed(PLUGIN, t -> task.run(), retired, atLeastOne(delayTicks)));
    }

    public static @Nullable ScheduledTask runEntityTimer(Entity entity,
                                                         Runnable task,
                                                         long delayTicks,
                                                         long periodTicks) {
        return runEntityTimer(entity, task, null, delayTicks, periodTicks);
    }

    public static @Nullable ScheduledTask runEntityTimer(Entity entity,
                                                         Runnable task,
                                                         @Nullable Runnable retired,
                                                         long delayTicks,
                                                         long periodTicks) {
        return timer(() -> entity.getScheduler().runAtFixedRate(
                PLUGIN, t -> task.run(), retired, atLeastOne(delayTicks), atLeastOne(periodTicks)));
    }

    // Target-aware: an entity's own thread, the global one for anyone else, such as the console

    public static @Nullable ScheduledTask runTargetAware(CommandSender target,
                                                         Runnable task) {
        return target instanceof Entity entity ? runEntity(entity, task) : runGlobal(task);
    }

    public static @Nullable ScheduledTask runTargetAwareLater(CommandSender target,
                                                              Runnable task,
                                                              long delayTicks) {
        return target instanceof Entity entity
                ? runEntityLater(entity, task, delayTicks)
                : runGlobalLater(task, delayTicks);
    }

    public static @Nullable ScheduledTask runTargetAwareTimer(CommandSender target,
                                                              Runnable task,
                                                              long delayTicks,
                                                              long periodTicks) {
        return runTargetAwareTimer(target, self -> task.run(), delayTicks, periodTicks);
    }

    // hands the task to its own body, so that it can cancel itself
    public static @Nullable ScheduledTask runTargetAwareTimer(CommandSender target,
                                                              Consumer<ScheduledTask> task,
                                                              long delayTicks,
                                                              long periodTicks) {
        return timer(() -> target instanceof Entity entity
                ? entity.getScheduler().runAtFixedRate(
                PLUGIN, task, null, atLeastOne(delayTicks), atLeastOne(periodTicks))
                : Bukkit.getGlobalRegionScheduler().runAtFixedRate(
                PLUGIN, task, atLeastOne(delayTicks), atLeastOne(periodTicks)));
    }

    // whether the caller is already on the thread runTargetAware would pick
    public static boolean isTargetThread(CommandSender target) {
        return target instanceof Entity entity
                ? Bukkit.isOwnedByCurrentRegion(entity)
                : Bukkit.isGlobalTickThread();
    }

    // Futures

    // hands a future's outcome to 'continuation': on the spot when it is done, otherwise on the actor's thread
    public static <T> void continueOn(CommandSender actor,
                                      CompletableFuture<T> future,
                                      BiConsumer<? super T, ? super Throwable> continuation) {
        switch (future.state()) {
            case SUCCESS -> continuation.accept(future.resultNow(), null);
            case FAILED -> continuation.accept(null, future.exceptionNow());
            case CANCELLED -> continuation.accept(null, new CancellationException());
            case RUNNING -> future.whenComplete((value, failure) -> runTargetAware(actor,
                    () -> continuation.accept(value, unwrap(failure))));
        }
    }

    // Internals

    private static @Nullable ScheduledTask once(Runnable task,
                                                Supplier<ScheduledTask> schedule) {
        if (PLUGIN.isEnabled()) {
            return schedule.get();
        }

        task.run();
        return null;
    }

    private static @Nullable ScheduledTask timer(Supplier<ScheduledTask> schedule) {
        return PLUGIN.isEnabled() ? schedule.get() : null;
    }

    private static @Nullable Throwable unwrap(@Nullable Throwable failure) {
        return failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null
                ? failure.getCause()
                : failure;
    }

    private static long atLeastOne(long value) {
        return Math.max(1L, value);
    }
}