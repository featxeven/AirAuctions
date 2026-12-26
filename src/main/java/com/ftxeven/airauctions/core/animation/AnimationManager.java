package com.ftxeven.airauctions.core.animation;

import com.ftxeven.airauctions.core.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// the '<anim:name>' and '<anim:name:loops>' tags of a text ('<a:...>' for short): the tick clock they run on, what
// each one shows and the loops that redraw them
public final class AnimationManager {

    // a backslash in front keeps a tag as text
    public static final Pattern TAG = Pattern.compile("(?<!\\\\)<(?:anim|a):([a-zA-Z0-9_-]+)(?::(\\d{1,4}))?>");

    private final Logger logger;
    private final Supplier<Map<String, Animation>> animations;
    private final AtomicLong tick = new AtomicLong();
    private @Nullable ScheduledTask clock;

    public AnimationManager(Logger logger,
                            Supplier<Map<String, Animation>> animations) {
        this.logger = logger;
        this.animations = animations;
    }

    // Clock

    public void start() {
        stop();
        clock = Scheduler.runGlobalTimer(tick::incrementAndGet, 1, 1);
    }

    public void stop() {
        if (clock != null) {
            clock.cancel();
            clock = null;
        }
    }

    public long currentTick() {
        return tick.get();
    }

    // Text

    public boolean has(String key) {
        return animations.get().containsKey(key);
    }

    // whether 'text' changes over time
    public boolean isAnimated(String text) {
        return moving(text).findAny().isPresent();
    }

    // each tag as the frame it shows, counting from 'startTick'. Unknown names stay as written
    public String resolve(String text,
                          long startTick) {
        if (text.indexOf('<') < 0) {
            return text;
        }

        Map<String, Animation> known = animations.get();
        long elapsed = Math.max(0, currentTick() - startTick);

        return TAG.matcher(text).replaceAll(tag -> {
            Animation animation = known.get(tag.group(1));

            return Matcher.quoteReplacement(animation != null
                    ? animation.frame(tag.group(1), elapsed, loops(tag))
                    : tag.group());
        });
    }

    public List<String> resolve(List<String> lines,
                                long startTick) {
        return lines.stream().map(line -> resolve(line, startTick)).toList();
    }

    // the shortest interval among the animations of 'text' that move, -1 when none does
    public int minInterval(String text) {
        return moving(text).mapToInt(use -> use.animation().interval()).min().orElse(-1);
    }

    // the ticks until every counted loop of 'text' has played out, 0 when there is none
    public long duration(String text) {
        return moving(text)
                .filter(use -> use.loops() != Animation.FOREVER)
                .mapToLong(use -> use.animation().length(use.loops()))
                .max()
                .orElse(0);
    }

    // gives one loop to each tag without a count, for text that has to end, such as a chat message
    public String ensureLoopCount(String text,
                                  String context) {
        return TAG.matcher(text).replaceAll(tag -> {
            if (tag.group(2) != null) {
                return tag.group();
            }

            logger.warning("Animation tag " + tag.group() + " used in " + context
                    + " without a loop count, defaulting to 1");
            return "<anim:" + tag.group(1) + ":1>";
        });
    }

    // Redrawing

    // runs 'frame' every tick on the target's thread with the ticks since 'startTick'. Once 'durationTicks' have passed
    // it stops and runs 'end'. Null when nothing was scheduled
    public @Nullable ScheduledTask scheduleRedrawLoop(CommandSender target,
                                                      long startTick,
                                                      long durationTicks,
                                                      LongConsumer frame,
                                                      Runnable end) {
        return Scheduler.runTargetAwareTimer(target, task -> {
            long elapsed = currentTick() - startTick;

            if (elapsed < durationTicks) {
                frame.accept(elapsed);
            } else {
                task.cancel();
                end.run();
            }
        }, 1, 1);
    }

    // the same until the caller cancels the task
    public @Nullable ScheduledTask scheduleInfiniteRedrawLoop(CommandSender target,
                                                              long startTick,
                                                              LongConsumer frame) {
        return scheduleRedrawLoop(target, startTick, Long.MAX_VALUE, frame, () -> {});
    }

    // Internals

    private record Use(Animation animation,
                       int loops) {
    }

    // the tags of 'text' that name an animation with more than one frame
    private Stream<Use> moving(String text) {
        Map<String, Animation> known = animations.get();

        return TAG.matcher(text).results()
                .flatMap(tag -> Stream.ofNullable(known.get(tag.group(1)))
                        .filter(Animation::moves)
                        .map(animation -> new Use(animation, loops(tag))));
    }

    private static int loops(MatchResult tag) {
        return tag.group(2) != null ? Integer.parseInt(tag.group(2)) : Animation.FOREVER;
    }
}