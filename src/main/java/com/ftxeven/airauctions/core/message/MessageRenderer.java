package com.ftxeven.airauctions.core.message;

import com.ftxeven.airauctions.core.animation.AnimationManager;
import com.ftxeven.airauctions.util.Scheduler;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

// puts a read message on a target's screen and keeps the animated parts moving. Runs on the target's thread
final class MessageRenderer {

    private final AnimationManager animations;
    private final BossBars bossBars;
    private final Logger logger;
    private final Titles titles;

    MessageRenderer(AnimationManager animations,
                    Titles titles,
                    BossBars bossBars,
                    Logger logger) {
        this.animations = animations;
        this.titles = titles;
        this.bossBars = bossBars;
        this.logger = logger;
    }

    // MiniMessage that never throws: what can't be parsed is shown as written
    static Component component(String text,
                               Map<String, Component> inserts,
                               Logger logger) {
        try {
            if (inserts.isEmpty()) {
                return MiniText.parseDynamic(text);
            }

            return MiniText.parse(text, TagResolver.resolver(inserts.entrySet().stream()
                    .map(insert -> Placeholder.component(insert.getKey(), insert.getValue()))
                    .toList()));
        } catch (Exception e) {
            logger.warning("Could not parse MiniMessage text '" + text + "': " + e.getMessage());
            return Component.text(text).children(List.copyOf(inserts.values()));
        }
    }

    void chat(CommandSender target,
              String line,
              Map<String, Component> inserts) {
        String text = animations.ensureLoopCount(line, "a chat message");
        long start = animations.currentTick();
        String[] last = {""};

        // only a frame that changed is sent
        Runnable frame = () -> {
            String next = animations.resolve(text, start);

            if (!next.equals(last[0])) {
                last[0] = next;

                if (!next.isEmpty()) {
                    target.sendMessage(component(next, inserts, logger));
                }
            }
        };

        frame.run();

        if (animations.isAnimated(text)) {
            animations.scheduleRedrawLoop(target, start, animations.duration(text), elapsed -> frame.run(), () -> {});
        }
    }

    // a title and its subtitle can sit on different lines, so they are put together after every tag has been seen
    void tags(CommandSender target,
              List<MessageTag> tags,
              String slot) {
        MessageTag.Title title = null;
        MessageTag.Subtitle subtitle = null;

        for (MessageTag tag : tags) {
            switch (tag) {
                case MessageTag.Sound sound -> sound(target, sound);
                case MessageTag.ActionBar bar -> actionBar(target, bar.text());
                case MessageTag.Title found -> title = found;
                case MessageTag.Subtitle found -> subtitle = found;
                case MessageTag.BossBar bar -> {
                    if (target instanceof Player player) {
                        bossBars.show(player, slot, bar);
                    }
                }
            }
        }

        if (target instanceof Player player && (title != null || subtitle != null)) {
            titles.show(player, title, subtitle);
        }
    }

    private void sound(CommandSender target,
                       MessageTag.Sound tag) {
        try {
            Sound sound = Sound.sound(Key.key(tag.key().toLowerCase(Locale.ROOT)), Sound.Source.MASTER,
                    tag.volume(), tag.pitch());

            if (target instanceof Entity) {
                target.playSound(sound, Sound.Emitter.self());
            } else {
                target.playSound(sound);
            }
        } catch (Exception e) {
            logger.warning("Invalid sound '" + tag.key() + "', skipping");
        }
    }

    private void actionBar(CommandSender target,
                           String written) {
        String text = animations.ensureLoopCount(written, "an action bar message");
        long start = animations.currentTick();

        // sent even when unchanged, or it would fade out
        Runnable frame = () -> target.sendActionBar(parse(animations.resolve(text, start)));

        frame.run();

        if (animations.isAnimated(text)) {
            animations.scheduleRedrawLoop(target, start, animations.duration(text), elapsed -> frame.run(), () -> {});
        }
    }

    private Component parse(String text) {
        return component(text, Map.of(), logger);
    }

    private static Duration ticks(long amount) {
        return Duration.ofMillis(amount * 50);
    }
}