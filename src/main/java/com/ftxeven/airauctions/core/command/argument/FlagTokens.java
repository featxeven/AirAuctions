package com.ftxeven.airauctions.core.command.argument;

import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

// optional '-key:value' arguments, typed in any order
public final class FlagTokens {

    private static final List<String> BOOLEANS = List.of("true", "false");

    private FlagTokens() {
    }

    // Parsing

    // reads 'args' from 'from' on. A flag typed twice keeps its last value
    public static Result parse(String[] args,
                               int from,
                               List<Flag<?>> flags) {
        Map<Flag<?>, Object> values = new HashMap<>();

        for (int i = from; i < args.length; i++) {
            String raw = args[i];
            Flag<?> flag = find(flags, keyOf(raw));

            if (flag == null) {
                return new Result.Unknown(raw);
            }

            String typed = raw.substring(raw.indexOf(':') + 1);
            Object value = flag.parser().apply(typed);

            if (value == null) {
                return new Result.Invalid(flag.key(), typed);
            }

            values.put(flag, value);
        }

        return new Result.Parsed(new Values(values));
    }

    public static @Nullable Boolean parseBoolean(String value) {
        if (value.equalsIgnoreCase("true")) {
            return Boolean.TRUE;
        }

        return value.equalsIgnoreCase("false") ? Boolean.FALSE : null;
    }

    // Tab-complete

    // unused keys, or the values of the key being typed. Flags start at 'from'
    public static List<String> suggest(String[] args,
                                       int from,
                                       List<Flag<?>> flags) {
        if (args.length <= from) {
            return List.of();
        }

        String current = args[args.length - 1];

        if (!current.isEmpty() && !current.startsWith("-")) {
            return List.of();
        }

        Set<String> used = Arrays.stream(args, from, args.length - 1)
                .map(FlagTokens::keyOf)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        if (current.indexOf(':') < 0) {
            List<String> keys = flags.stream()
                    .filter(flag -> !used.contains(flag.key()))
                    .map(flag -> "-" + flag.key() + ":")
                    .toList();

            return TabSources.matching(keys, current);
        }

        Flag<?> flag = find(flags, keyOf(current));

        if (flag == null || used.contains(flag.key())) {
            return List.of();
        }

        List<String> values = flag.suggestions().get().stream()
                .map(value -> "-" + flag.key() + ":" + value)
                .toList();

        return TabSources.matching(values, current);
    }

    // Internals

    private static @Nullable String keyOf(String raw) {
        int colon = raw.indexOf(':');

        return raw.startsWith("-") && colon >= 2
                ? raw.substring(1, colon).toLowerCase(Locale.ROOT)
                : null;
    }

    private static @Nullable Flag<?> find(List<Flag<?>> flags,
                                          @Nullable String key) {
        for (Flag<?> flag : flags) {
            if (flag.key().equals(key)) {
                return flag;
            }
        }

        return null;
    }

    // Types

    // one flag a command takes. 'parser' returns null to reject, 'suggestions' is read on each tab-complete
    public record Flag<T>(String key,
                          Supplier<List<String>> suggestions,
                          Function<String, T> parser) {

        public static Flag<Boolean> bool(String key) {
            return new Flag<>(key, () -> BOOLEANS, FlagTokens::parseBoolean);
        }

        // any text but a blank one
        public static Flag<String> text(String key,
                                        Supplier<List<String>> suggestions) {
            return new Flag<>(key, suggestions, value -> value.isBlank() ? null : value);
        }

        // typed like "90" or "1h30m" in the configured units, read as whole seconds
        public static Flag<Integer> duration(String key,
                                             DurationUnits units) {
            return new Flag<>(key, List::of, value -> {
                OptionalInt seconds = units.parseSeconds(value, null);
                return seconds.isPresent() ? seconds.getAsInt() : null;
            });
        }
    }

    // what was typed, by flag
    public record Values(Map<Flag<?>, Object> byFlag) {

        // null when the flag wasn't typed
        @SuppressWarnings("unchecked")
        public <T> @Nullable T get(Flag<T> flag) {
            return (T) byFlag.get(flag);
        }
    }

    public sealed interface Result {

        record Parsed(Values values) implements Result {}

        record Unknown(String raw) implements Result {}

        record Invalid(String key,
                       String value) implements Result {}
    }
}