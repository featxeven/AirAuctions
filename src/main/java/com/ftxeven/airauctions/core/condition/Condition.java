package com.ftxeven.airauctions.core.condition;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.DoubleBinaryOperator;

// a parsed condition
public sealed interface Condition {

    record Comparison(Expr left,
                      Operator operator,
                      Expr right) implements Condition {}

    record And(List<Condition> parts) implements Condition {
        public And {
            parts = List.copyOf(parts);
        }
    }

    record Or(List<Condition> parts) implements Condition {
        public Or {
            parts = List.copyOf(parts);
        }
    }

    // the first symbol that fits is taken, so longer ones come before the ones they start with
    enum Operator {
        NOT_CONTAINS("!<>"),
        EQUALS("=="),
        NOT_EQUALS("!="),
        EQUALS_CI("=~"),
        NOT_EQUALS_CI("!~"),
        GREATER_OR_EQUAL(">="),
        LESS_OR_EQUAL("<="),
        CONTAINS("<>"),
        STARTS_WITH("|-"),
        ENDS_WITH("-|"),
        GREATER(">"),
        LESS("<");

        private final String symbol;

        Operator(String symbol) {
            this.symbol = symbol;
        }

        public String symbol() {
            return symbol;
        }

        // the operator written at 'index' of 'text', null when there is none
        static @Nullable Operator at(String text,
                                     int index) {
            for (Operator operator : values()) {
                if (text.startsWith(operator.symbol, index)) {
                    return operator;
                }
            }

            return null;
        }
    }

    sealed interface Expr {

        record Literal(String text) implements Expr {}

        record Placeholder(String key) implements Expr {}

        record BinaryOp(Expr left,
                        ArithOperator operator,
                        Expr right) implements Expr {}

        enum ArithOperator {
            ADD("+", Double::sum),
            SUBTRACT("-", (left, right) -> left - right),
            MULTIPLY("*", (left, right) -> left * right),
            DIVIDE("/", (left, right) -> left / right),
            MODULO("MOD", (left, right) -> left % right);

            private final String symbol;
            private final DoubleBinaryOperator math;

            ArithOperator(String symbol,
                          DoubleBinaryOperator math) {
                this.symbol = symbol;
                this.math = math;
            }

            public String symbol() {
                return symbol;
            }

            public double apply(double left,
                                double right) {
                return math.applyAsDouble(left, right);
            }
        }
    }
}