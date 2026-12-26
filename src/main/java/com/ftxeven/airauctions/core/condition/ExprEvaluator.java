package com.ftxeven.airauctions.core.condition;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.function.Function;

// the values of expressions, as numbers or as text
public final class ExprEvaluator {

    private ExprEvaluator() {
    }

    // 'text' as a number or as arithmetic over numbers, such as '(3 - 1) * 20'. NaN when it is neither
    public static double calculate(String text) {
        double number = parseNumber(text);

        if (!Double.isNaN(number)) {
            return number;
        }

        try {
            return asNumber(ConditionParser.parseExpression(text), key -> "");
        } catch (ConditionParser.SyntaxException e) {
            return Double.NaN;
        }
    }

    public static double asNumber(Condition.Expr expr,
                                  Function<String, String> placeholders) {
        return switch (expr) {
            case Condition.Expr.Literal literal -> parseNumber(literal.text());
            case Condition.Expr.Placeholder placeholder -> parseNumber(asString(placeholder, placeholders));
            case Condition.Expr.BinaryOp op -> op.operator()
                    .apply(asNumber(op.left(), placeholders), asNumber(op.right(), placeholders));
        };
    }

    public static String asString(Condition.Expr expr,
                                  Function<String, String> placeholders) {
        return switch (expr) {
            case Condition.Expr.Literal literal -> literal.text();
            case Condition.Expr.Placeholder placeholder ->
                    Objects.requireNonNullElse(placeholders.apply(placeholder.key()), "");
            case Condition.Expr.BinaryOp op -> formatNumber(asNumber(op, placeholders));
        };
    }

    // a plain number, NaN otherwise
    public static double parseNumber(String text) {
        try {
            return new BigDecimal(text.trim()).doubleValue();
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    // without decimals when whole, and never in scientific notation
    public static String formatNumber(double value) {
        return Double.isFinite(value)
                ? BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
                : String.valueOf(value);
    }
}