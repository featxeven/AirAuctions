package com.ftxeven.airauctions.core.message;

import com.ftxeven.airauctions.core.animation.AnimationManager;
import com.ftxeven.airauctions.core.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

// the boss bars on screen, one per player and slot: showing into a taken slot replaces what is there.
// A bar with a duration hides itself, one without stays until hidden
public final class BossBars {

    private final Map<UUID, Map<String, Shown>> shown = new ConcurrentHashMap<>();
    private final AnimationManager animations;
    private final Logger logger;

    BossBars(AnimationManager animations,
             Logger logger) {
        this.animations = animations;
        this.logger = logger;
    }

    public void show(Player player,
                     String slot,
                     MessageTag.BossBar tag) {
        long start = animations.currentTick();
        BossBar bar = BossBar.bossBar(
                MessageRenderer.component(animations.resolve(tag.text(), start), Map.of(), logger),
                tag.progress(),
                tag.color(),
                tag.overlay());
        ScheduledTask task = schedule(player, slot, bar, tag, start);

        Shown previous = shown.computeIfAbsent(player.getUniqueId(), uuid -> new ConcurrentHashMap<>())
                .put(slot, new Shown(bar, task));

        if (previous != null) {
            previous.remove(player);
        }

        player.showBossBar(bar);
    }

    public void hide(UUID uuid,
                     String slot) {
        Map<String, Shown> bars = shown.get(uuid);
        Shown removed = bars != null ? bars.remove(slot) : null;

        if (removed != null) {
            removed.remove(Bukkit.getPlayer(uuid));
        }
    }

    // every slot of a player, such as when they leave
    public void clear(UUID uuid) {
        Map<String, Shown> bars = shown.remove(uuid);

        if (bars != null) {
            Player player = Bukkit.getPlayer(uuid);
            bars.values().forEach(entry -> entry.remove(player));
        }
    }

    // what redraws the bar and ends it. Null when neither is needed
    private @Nullable ScheduledTask schedule(Player player,
                                             String slot,
                                             BossBar bar,
                                             MessageTag.BossBar tag,
                                             long start) {
        boolean timed = tag.duration() > 0;
        boolean countdown = timed && tag.countdown();
        Runnable end = () -> expire(player.getUniqueId(), slot, bar);

        if (tag.countdown() && !timed) {
            logger.warning("A bossbar without a duration has nothing to count down, ignoring 'countdown'");
        }

        if (!animations.isAnimated(tag.text()) && !countdown) {
            return timed ? Scheduler.runTargetAwareLater(player, end, tag.duration()) : null;
        }

        String[] last = new String[1];
        Runnable rename = () -> {
            String next = animations.resolve(tag.text(), start);

            if (!next.equals(last[0])) {
                last[0] = next;
                bar.name(MessageRenderer.component(next, Map.of(), logger));
            }
        };

        if (!timed) {
            return animations.scheduleInfiniteRedrawLoop(player, start, elapsed -> rename.run());
        }

        return animations.scheduleRedrawLoop(player, start, tag.duration(), elapsed -> {
            rename.run();

            if (countdown) {
                bar.progress(Math.max(0f, tag.progress() * (1f - (float) elapsed / tag.duration())));
            }
        }, end);
    }

    // a bar's own end: whatever has taken its slot since stays
    private void expire(UUID uuid,
                        String slot,
                        BossBar bar) {
        Map<String, Shown> bars = shown.get(uuid);
        Shown current = bars != null ? bars.get(slot) : null;

        if (current != null && current.bar() == bar) {
            hide(uuid, slot);
        }
    }

    // Types

    private record Shown(BossBar bar,
                         @Nullable ScheduledTask task) {

        private void remove(@Nullable Player player) {
            if (task != null) {
                task.cancel();
            }

            if (player != null) {
                player.hideBossBar(bar);
            }
        }
    }
}