package com.ftxeven.airauctions.core.command.argument;

import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// optional '-key:value' arguments, typed in any order
public final class FlagTokens {

    private FlagTokens() {
    }

    // Parsing

    public static Token read(String raw,
                             List<Flag> flags) {
        String key = keyOf(raw);

        return key != null && find(flags, key) != null
                ? new Token.Pair(key, raw.substring(raw.indexOf(':') + 1))
                : new Token.Unknown(raw);
    }

    public static @Nullable Boolean parseBoolean(String value) {
        if (value.equalsIgnoreCase("true")) {
            return Boolean.TRUE;
        }

        return value.equalsIgnoreCase("false") ? Boolean.FALSE : null;
    }

    // Tab-complete

    // unused keys, or the values of the key being typed. 'dynamicValues' wins over a flag's own values
    public static List<String> suggestTokens(List<Flag> flags,
                                             String[] priorTokens,
                                             String currentToken,
                                             Function<String, List<String>> dynamicValues) {
        if (!currentToken.isEmpty() && !currentToken.startsWith("-")) {
            return List.of();
        }

        Set<String> used = Stream.of(priorTokens)
                .map(FlagTokens::keyOf)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        int colon = currentToken.indexOf(':');

        if (colon < 0) {
            List<String> keys = flags.stream()
                    .filter(flag -> !used.contains(flag.key()))
                    .map(flag -> "-" + flag.key() + ":")
                    .toList();

            return TabSources.matching(keys, currentToken);
        }

        String key = currentToken.substring(1, colon).toLowerCase(Locale.ROOT);

        if (used.contains(key)) {
            return List.of();
        }

        List<String> values = dynamicValues.apply(key);

        if (values.isEmpty()) {
            Flag flag = find(flags, key);
            values = flag != null ? flag.values() : List.of();
        }

        return TabSources.matching(
                values.stream().map(value -> "-" + key + ":" + value).toList(),
                currentToken
        );
    }

    // Internals

    private static @Nullable String keyOf(String raw) {
        int colon = raw.indexOf(':');

        return raw.startsWith("-") && colon >= 2
                ? raw.substring(1, colon).toLowerCase(Locale.ROOT)
                : null;
    }

    private static @Nullable Flag find(List<Flag> flags,
                                       String key) {
        return flags.stream()
                .filter(flag -> flag.key().equals(key))
                .findFirst()
                .orElse(null);
    }

    // Types

    public record Flag(String key,
                       List<String> values) {

        public static Flag any(String key) {
            return new Flag(key, List.of());
        }

        public static Flag bool(String key) {
            return new Flag(key, List.of("true", "false"));
        }
    }

    public sealed interface Token {

        record Pair(String key,
                    String value) implements Token {}

        record Unknown(String raw) implements Token {}
    }
}