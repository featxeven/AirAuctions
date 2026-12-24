package com.ftxeven.airauctions.core.message;

import net.kyori.adventure.bossbar.BossBar.Color;
import net.kyori.adventure.bossbar.BossBar.Overlay;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// what a message line can do besides being chat, written inline as <sound:name:volume:pitch> or <type:'text':a:b>
public sealed interface MessageTag {

    Pattern START = Pattern.compile("<(sound|actionbar|title|subtitle|bossbar):", Pattern.CASE_INSENSITIVE);

    // hands every tag of 'line' to 'tags', its text run through 'resolve', and returns what is written around them.
    // A tag that can't be read is warned about and stays in the text
    static String scan(String line,
                       UnaryOperator<String> resolve,
                       Logger logger,
                       Consumer<MessageTag> tags) {
        Matcher matcher = START.matcher(line);
        StringBuilder rest = new StringBuilder();
        int copied = 0;
        int from = 0;

        while (matcher.find(from)) {
            String type = matcher.group(1).toLowerCase(Locale.ROOT);
            int close = type.equals("sound")
                    ? sound(line, matcher.end(), logger, tags)
                    : quoted(type, line, matcher.end(), resolve, logger, tags);

            if (close < 0) {
                from = matcher.end();
                continue;
            }

            rest.append(line, copied, matcher.start());
            copied = from = close + 1;
        }

        return rest.append(line, copied, line.length()).toString();
    }

    // the index of the closing '>', or -1. The sound's name may hold ':' itself
    private static int sound(String line,
                             int start,
                             Logger logger,
                             Consumer<MessageTag> tags) {
        int close = line.indexOf('>', start);
        String[] parts = close < 0 ? new String[0] : line.substring(start, close).split(":");
        int name = parts.length - 2;

        if (name < 1) {
            logger.warning("Malformed <sound:name:volume:pitch> tag in message: " + line);
            return -1;
        }

        tags.accept(new Sound(
                String.join(":", Arrays.copyOf(parts, name)),
                value(parts[name], 1f, Float::parseFloat, "sound volume", logger),
                value(parts[name + 1], 1f, Float::parseFloat, "sound pitch", logger)));

        return close;
    }

    // the same for the tags that carry text
    private static int quoted(String type,
                              String line,
                              int start,
                              UnaryOperator<String> resolve,
                              Logger logger,
                              Consumer<MessageTag> tags) {
        int quote = line.startsWith("'", start) ? closingQuote(line, start + 1) : -1;
        int close = quote < 0 ? -1 : line.indexOf('>', quote + 1);

        if (close < 0) {
            logger.warning("Malformed <" + type + ":'...'> tag in message: " + line);
            return -1;
        }

        String text = resolve.apply(line.substring(start + 1, quote).replace("''", "'"));
        String[] written = line.substring(quote + 1, close).split(":", -1);
        String[] params = Arrays.copyOfRange(written, 1, written.length);

        tags.accept(switch (type) {
            case "actionbar" -> new ActionBar(text);
            case "title" -> new Title(text, Timing.read(params, logger));
            case "subtitle" -> new Subtitle(text, Timing.read(params, logger));
            case "bossbar" -> new BossBar(text,
                    value(param(params, 0), 60L, Long::parseLong, "bossbar duration", logger),
                    BossBar.readColor(param(params, 1), logger),
                    BossBar.readOverlay(param(params, 2), logger),
                    value(param(params, 3), 1f, Float::parseFloat, "bossbar progress", logger),
                    value(param(params, 4), false, Boolean::parseBoolean, "bossbar countdown", logger));
            default -> throw new IllegalStateException("Unknown tag type: " + type);
        });

        return close;
    }

    // a quote only closes the text before '>' or ':', so an apostrophe inside it needs no escaping
    private static int closingQuote(String line,
                                    int from) {
        for (int i = from; i < line.length() - 1; i++) {
            if (line.startsWith("''", i)) {
                i++; // an escaped quote
            } else if (line.charAt(i) == '\'' && (line.charAt(i + 1) == '>' || line.charAt(i + 1) == ':')) {
                return i;
            }
        }

        return -1;
    }

    // null when it wasn't written, so the default applies
    private static @Nullable String param(String[] params,
                                          int index) {
        return index < params.length && !params[index].isBlank() ? params[index] : null;
    }

    // 'raw' as 'reader' understands it, or 'fallback' when it wasn't written or can't be read
    private static <T> T value(@Nullable String raw,
                               T fallback,
                               Function<String, T> reader,
                               String label,
                               Logger logger) {
        if (raw == null) {
            return fallback;
        }

        try {
            return reader.apply(raw.trim());
        } catch (IllegalArgumentException e) {
            logger.warning("Invalid " + label + " '" + raw + "', using " + fallback);
            return fallback;
        }
    }

    // Types

    record Sound(String key,
                 float volume,
                 float pitch) implements MessageTag {}

    record ActionBar(String text) implements MessageTag {}

    record Title(String text,
                 Timing timing) implements MessageTag {}

    record Subtitle(String text,
                    Timing timing) implements MessageTag {}

    // of a title screen, in ticks
    record Timing(long fadeIn,
                  long stay,
                  long fadeOut) {

        private static Timing read(String[] params,
                                   Logger logger) {
            return new Timing(
                    value(param(params, 0), 20L, Long::parseLong, "title fade-in", logger),
                    value(param(params, 1), 60L, Long::parseLong, "title stay", logger),
                    value(param(params, 2), 20L, Long::parseLong, "title fade-out", logger));
        }

        // how long it is up before fading out
        long hold() {
            return fadeIn + stay;
        }
    }

    // times are in ticks. A 'duration' of 0 or less keeps the bar up until its slot is hidden
    record BossBar(String text,
                   long duration,
                   Color color,
                   Overlay overlay,
                   float progress,
                   boolean countdown) implements MessageTag {

        public BossBar {
            progress = Math.clamp(progress, 0f, 1f);
        }

        // also for files that name these outside a tag
        public static Color readColor(@Nullable String raw,
                                      Logger logger) {
            return value(raw, Color.WHITE, name -> Color.valueOf(name.toUpperCase(Locale.ROOT)),
                    "bossbar color", logger);
        }

        public static Overlay readOverlay(@Nullable String raw,
                                          Logger logger) {
            return value(raw, Overlay.PROGRESS, name -> Overlay.valueOf(name.toUpperCase(Locale.ROOT)),
                    "bossbar overlay", logger);
        }
    }
}