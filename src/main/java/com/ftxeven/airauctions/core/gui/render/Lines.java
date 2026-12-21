package com.ftxeven.airauctions.core.gui.render;

import com.ftxeven.airauctions.util.Placeholders;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

// what is done to a line of text before it is used: '=flag' / '!=flag' prefixes decide whether it applies at all,
// and a list of lines is expanded and trimmed. Shared by action lines, lore and dialogs
public final class Lines {

    public static final Function<String, String> NO_FLAGS = key -> "false";

    private record Flag(String key,
                        boolean negated) {
    }

    private record Gated(List<Flag> flags,
                         String remainder) {
    }

    private static final Map<String, Gated> CACHE = new ConcurrentHashMap<>();

    private Lines() {
    }

    // The line without its flags, or empty when one of them doesn't hold
    public static Optional<String> apply(String raw,
                                         Function<String, String> flags) {
        if (raw.isEmpty() || (raw.charAt(0) != '=' && raw.charAt(0) != '!')) {
            return Optional.of(raw);
        }

        Gated gated = CACHE.computeIfAbsent(raw, Lines::parse);

        for (Flag flag : gated.flags()) {
            if ("true".equalsIgnoreCase(flags.apply(flag.key())) == flag.negated()) {
                return Optional.empty();
            }
        }

        return Optional.of(gated.remainder());
    }

    // the line without its flags, whether or not they hold
    public static String strip(String raw) {
        return parse(raw).remainder();
    }

    public static boolean anyApplicable(List<String> lines,
                                        Function<String, String> flags) {
        return lines.stream().anyMatch(line -> apply(line, flags).isPresent());
    }

    // Drops the lines whose flags don't hold, and the flags from the ones that stay
    public static List<String> gate(List<String> lines,
                                    Function<String, String> flags) {
        List<String> result = new ArrayList<>(lines.size());

        for (String line : lines) {
            apply(line, flags).ifPresent(result::add);
        }

        return result;
    }

    // placeholders can hold several lines: each one becomes a line of its own, and empty ones are dropped
    public static List<String> expand(Player viewer,
                                      List<String> lines,
                                      Map<String, String> placeholders) {
        List<String> expanded = new ArrayList<>(lines.size());

        for (String line : lines) {
            for (String part : Placeholders.apply(viewer, line, placeholders).split("\n", -1)) {
                if (!part.isEmpty()) {
                    expanded.add(part);
                }
            }
        }

        return expanded;
    }

    // Without the empty lines and the blank ones at the end.
    public static List<String> trim(List<String> lines) {
        List<String> kept = new ArrayList<>(lines.size());

        for (String line : lines) {
            if (!line.isEmpty()) {
                kept.add(line);
            }
        }

        int end = kept.size();

        while (end > 0 && kept.get(end - 1).isBlank()) {
            end--;
        }

        return kept.subList(0, end);
    }

    private static Gated parse(String raw) {
        List<Flag> flags = new ArrayList<>();
        int i = 0;

        while (true) {
            boolean negated = raw.startsWith("!=", i);
            int sigil = negated ? 2 : (raw.startsWith("=", i) ? 1 : 0);

            if (sigil == 0) {
                break;
            }

            int keyEnd = i + sigil;

            while (keyEnd < raw.length() && raw.charAt(keyEnd) != ' ') {
                keyEnd++;
            }

            if (keyEnd == i + sigil) {
                break;
            }

            flags.add(new Flag(raw.substring(i + sigil, keyEnd), negated));
            i = keyEnd < raw.length() ? keyEnd + 1 : keyEnd;
        }

        return new Gated(List.copyOf(flags), raw.substring(i));
    }
}