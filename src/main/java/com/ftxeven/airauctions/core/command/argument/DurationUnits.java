package com.ftxeven.airauctions.core.command.argument;

import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class DurationUnits {

    public static final long TICKS_PER_SECOND = 20;
    private static final Pattern SEGMENT = Pattern.compile("(\\d+)([a-zA-Z]+)");

    private final Supplier<Map<String, DurationUnit>> units;

    public DurationUnits(Supplier<Map<String, DurationUnit>> units) {
        this.units = units;
    }

    public List<String> keys(@Nullable String filter) {
        return List.copyOf(allowed(filter).keySet());
    }

    // Parsing

    // ticks of a bare number (in the first allowed unit) or of segments run together: "300", "5m", "2h45m"
    public OptionalLong parse(@Nullable String raw,
                              @Nullable String filter) {
        Map<String, DurationUnit> allowed = allowed(filter);

        if (raw == null || raw.isBlank() || allowed.isEmpty()) {
            return OptionalLong.empty();
        }

        String text = raw.replaceAll("\\s+", "");

        try {
            if (text.chars().allMatch(Character::isDigit)) {
                DurationUnit first = allowed.values().iterator().next();
                return OptionalLong.of(Math.multiplyExact(Long.parseLong(text), first.ticks()));
            }

            return parseSegments(text, allowed);
        } catch (NumberFormatException | ArithmeticException e) {
            return OptionalLong.empty();
        }
    }

    public OptionalInt parseSeconds(@Nullable String raw,
                                    @Nullable String filter) {
        OptionalLong ticks = parse(raw, filter);
        return ticks.isPresent() ? wholeSeconds(ticks.getAsLong()) : OptionalInt.empty();
    }

    public static OptionalInt wholeSeconds(long ticks) {
        long seconds = ticks / TICKS_PER_SECOND;

        return ticks % TICKS_PER_SECOND == 0 && seconds <= Integer.MAX_VALUE
                ? OptionalInt.of((int) seconds)
                : OptionalInt.empty();
    }

    private static OptionalLong parseSegments(String text,
                                              Map<String, DurationUnit> allowed) {
        Matcher matcher = SEGMENT.matcher(text);
        Set<String> used = new HashSet<>();
        long total = 0;
        int end = 0;

        while (matcher.find()) {
            String unit = matcher.group(2);
            String key = allowed.keySet().stream().filter(unit::equalsIgnoreCase).findFirst().orElse(null);

            if (matcher.start() != end || key == null || !used.add(key)) {
                return OptionalLong.empty();
            }

            long amount = Long.parseLong(matcher.group(1));
            total = Math.addExact(total, Math.multiplyExact(amount, allowed.get(key).ticks()));
            end = matcher.end();
        }

        return end > 0 && end == text.length() ? OptionalLong.of(total) : OptionalLong.empty();
    }

    // the units a filter such as "<s, m, h>" lets through, in declared order
    private Map<String, DurationUnit> allowed(@Nullable String filter) {
        Map<String, DurationUnit> all = units.get();

        if (filter == null || filter.isBlank()) {
            return all;
        }

        String list = filter.trim();

        if (list.startsWith("<") && list.endsWith(">")) {
            list = list.substring(1, list.length() - 1);
        }

        Set<String> wanted = Arrays.stream(list.split(",")).map(String::trim).collect(Collectors.toSet());
        Map<String, DurationUnit> allowed = new LinkedHashMap<>(all);
        allowed.keySet().retainAll(wanted);

        return allowed;
    }

    // Types

    public record DurationUnit(int ticks) {}
}