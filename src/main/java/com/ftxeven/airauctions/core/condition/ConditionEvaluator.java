package com.ftxeven.airauctions.core.condition;

import com.ftxeven.airauctions.core.cache.BoundedCache;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.ftxeven.airauctions.core.condition.ExprEvaluator.asString;
import static com.ftxeven.airauctions.core.condition.ExprEvaluator.parseNumber;

// whether written conditions hold. Each is parsed once, and one that can't be parsed never holds
public final class ConditionEvaluator {

    private static final int MAX_CACHED = 4096;

    private final BoundedCache<String, Optional<Condition>> cache = new BoundedCache<>(MAX_CACHED);
    private final Consumer<String> onParseFailure;

    public ConditionEvaluator(Consumer<String> onParseFailure) {
        this.onParseFailure = onParseFailure;
    }

    // true when all of them hold, so also when there are none
    public boolean evaluate(List<String> conditions,
                            Function<String, String> placeholders) {
        return conditions.stream().allMatch(raw -> evaluate(raw, placeholders));
    }

    public boolean evaluate(String raw,
                            Function<String, String> placeholders) {
        return cache.get(raw, this::parse)
                .map(condition -> test(condition, placeholders))
                .orElse(false);
    }

    // Internals

    private Optional<Condition> parse(String raw) {
        try {
            return Optional.of(ConditionParser.parse(raw));
        } catch (ConditionParser.SyntaxException e) {
            onParseFailure.accept("Condition '" + raw + "' failed to parse: " + e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean test(Condition condition,
                                Function<String, String> placeholders) {
        return switch (condition) {
            case Condition.Comparison comparison -> compare(comparison, placeholders);
            case Condition.And and -> and.parts().stream().allMatch(part -> test(part, placeholders));
            case Condition.Or or -> or.parts().stream().anyMatch(part -> test(part, placeholders));
        };
    }

    private static boolean compare(Condition.Comparison comparison,
                                   Function<String, String> placeholders) {
        String left = asString(comparison.left(), placeholders);
        String right = asString(comparison.right(), placeholders);

        return switch (comparison.operator()) {
            case EQUALS -> same(left, right, false);
            case NOT_EQUALS -> !same(left, right, false);
            case EQUALS_CI -> same(left, right, true);
            case NOT_EQUALS_CI -> !same(left, right, true);
            case CONTAINS -> left.contains(right);
            case NOT_CONTAINS -> !left.contains(right);
            case STARTS_WITH -> left.startsWith(right);
            case ENDS_WITH -> left.endsWith(right);
            case GREATER -> parseNumber(left) > parseNumber(right);
            case LESS -> parseNumber(left) < parseNumber(right);
            case GREATER_OR_EQUAL -> parseNumber(left) >= parseNumber(right);
            case LESS_OR_EQUAL -> parseNumber(left) <= parseNumber(right);
        };
    }

    // numbers are compared by value, so that '1.0' is '1'
    private static boolean same(String left,
                                String right,
                                boolean ignoreCase) {
        double first = parseNumber(left);
        double second = parseNumber(right);

        if (!Double.isNaN(first) && !Double.isNaN(second)) {
            return first == second;
        }

        return ignoreCase ? left.equalsIgnoreCase(right) : left.equals(right);
    }
}