package com.ftxeven.airauctions.core.message;

import com.ftxeven.airauctions.core.animation.AnimationManager;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

// the title screens, one per player. A title and a subtitle make up one screen, timed by the title when there is one
public final class Titles {

    private final Map<UUID, Shown> shown = new ConcurrentHashMap<>();
    private final AnimationManager animations;
    private final Logger logger;

    Titles(AnimationManager animations,
           Logger logger) {
        this.animations = animations;
        this.logger = logger;
    }

    // one of the two may be null
    void show(Player player,
              MessageTag.@Nullable Title title,
              MessageTag.@Nullable Subtitle subtitle) {
        long now = animations.currentTick();
        Shown previous = shown.get(player.getUniqueId());

        // a subtitle sent under a title that is still up keeps that title and its clock
        boolean under = title == null && previous != null && previous.title() != null
                && now < previous.start() + previous.timing().hold();
        // parts sent in the same tick, such as by two actions of one list, are one screen
        boolean joins = under || previous != null && previous.sent() == now;

        MessageTag.Title main = title == null && joins ? previous.title() : title;
        MessageTag.Subtitle sub = subtitle == null && joins ? previous.subtitle() : subtitle;
        MessageTag.Timing timing = main != null ? main.timing() : sub.timing();

        long start = under ? previous.start() : now;
        long age = now - start;
        long fadeIn = age == 0 ? timing.fadeIn() : 0;
        long animateFrom = start + timing.fadeIn();

        String top = main != null ? main.text() : "";
        String bottom = sub != null ? sub.text() : "";

        cancel(previous);
        draw(player, top, bottom, animateFrom, fadeIn, timing.hold() - age - fadeIn, timing.fadeOut());

        ScheduledTask task = null;

        if (animations.isAnimated(top) || animations.isAnimated(bottom)) {
            task = animations.scheduleRedrawLoop(player, start, timing.hold(), elapsed -> {
                if (elapsed >= timing.fadeIn()) {
                    draw(player, top, bottom, animateFrom, 0, 4, 0);
                }
            }, () -> draw(player, top, bottom, animateFrom, 0, 0, timing.fadeOut()));
        }

        shown.put(player.getUniqueId(), new Shown(main, sub, timing, start, now, task));
    }

    // such as when they leave
    public void clear(UUID uuid) {
        cancel(shown.remove(uuid));
    }

    private void draw(Player player,
                      String title,
                      String subtitle,
                      long start,
                      long fadeIn,
                      long stay,
                      long fadeOut) {
        player.showTitle(Title.title(
                component(title, start),
                component(subtitle, start),
                Title.Times.times(ticks(fadeIn), ticks(stay), ticks(fadeOut))));
    }

    private Component component(String text,
                                long start) {
        return MessageRenderer.component(animations.resolve(text, start), Map.of(), logger);
    }

    private static void cancel(@Nullable Shown screen) {
        if (screen != null && screen.task() != null) {
            screen.task().cancel();
        }
    }

    private static Duration ticks(long amount) {
        return Duration.ofMillis(amount * 50);
    }

    // Types

    private record Shown(MessageTag.@Nullable Title title,
                         MessageTag.@Nullable Subtitle subtitle,
                         MessageTag.Timing timing,
                         long start,
                         long sent,
                         @Nullable ScheduledTask task) {}
}