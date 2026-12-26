package com.ftxeven.airauctions.core.condition;

import com.ftxeven.airauctions.core.condition.Condition.Expr;
import com.ftxeven.airauctions.core.condition.Condition.Expr.ArithOperator;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import static com.ftxeven.airauctions.core.condition.Condition.Expr.ArithOperator.*;

// reads '%level% >= 5 AND (%world% == nether OR %rank% =~ vip)', or the prefix form 'OR %a% == 1 %b% == 2'
public final class ConditionParser {

    private enum Type {
        VALUE,
        PLACEHOLDER,
        SYMBOL,
        COMPARISON
    }

    private record Token(Type type,
                         String text) {

        // a symbol or a keyword, which a placeholder never is
        private boolean is(String word) {
            return type != Type.PLACEHOLDER && text.equalsIgnoreCase(word);
        }
    }

    private record Split(Expr right,
                         @Nullable Expr next) {
    }

    private static final Token END = new Token(Type.SYMBOL, "");

    private final List<Token> tokens;
    private int pos;

    private ConditionParser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public static Condition parse(String raw) {
        ConditionParser parser = new ConditionParser(tokenize(raw));
        Condition condition = parser.root();
        parser.expectEnd();

        return condition;
    }

    // arithmetic on its own, without comparisons
    public static Expr parseExpression(String raw) {
        return expression(tokenize(raw));
    }

    // Conditions

    private Condition root() {
        if (take("AND")) {
            return new Condition.And(prefixed());
        }

        return take("OR") ? new Condition.Or(prefixed()) : or();
    }

    private Condition or() {
        List<Condition> parts = new ArrayList<>(List.of(and()));

        while (take("OR")) {
            parts.add(and());
        }

        return parts.size() == 1 ? parts.getFirst() : new Condition.Or(parts);
    }

    private Condition and() {
        List<Condition> parts = new ArrayList<>(List.of(atom()));

        while (take("AND")) {
            parts.add(atom());
        }

        return parts.size() == 1 ? parts.getFirst() : new Condition.And(parts);
    }

    private Condition atom() {
        // a '(' opens either a group of conditions or a sum, as in '(%a% + 1) * 2 > 5'
        if (!peek().is("(") || !groupsConditions()) {
            return comparison();
        }

        pos++;
        Condition inner = or();
        expect(")");

        return inner;
    }

    private Condition comparison() {
        return new Condition.Comparison(sum(), operator(next()), sum());
    }

    // whether the '(' ahead holds a comparison, AND or OR before it closes
    private boolean groupsConditions() {
        boolean conditions = false;
        int depth = 0;

        for (int i = pos; i < tokens.size(); i++) {
            Token token = tokens.get(i);

            if (token.is("(")) {
                depth++;
            } else if (token.is(")")) {
                if (--depth == 0) {
                    return conditions;
                }
            } else if (token.type() == Type.COMPARISON || token.is("AND") || token.is("OR")) {
                conditions = true;
            }
        }

        throw new SyntaxException("Unbalanced parentheses");
    }

    // Prefix form

    private List<Condition> prefixed() {
        List<Integer> operators = new ArrayList<>();

        for (int i = pos; i < tokens.size(); i++) {
            if (tokens.get(i).type() == Type.COMPARISON) {
                operators.add(i);
            }
        }

        if (operators.size() < 2) {
            throw new SyntaxException("The AND / OR prefix form needs at least two comparisons");
        }

        List<Condition> comparisons = new ArrayList<>(operators.size());
        Expr left = expression(tokens.subList(pos, operators.getFirst()));

        for (int i = 0; i < operators.size(); i++) {
            int at = operators.get(i);
            Split split = i + 1 < operators.size()
                    ? split(at + 1, operators.get(i + 1))
                    : new Split(expression(tokens.subList(at + 1, tokens.size())), null);

            comparisons.add(new Condition.Comparison(left, operator(tokens.get(at)), split.right()));
            left = split.next();
        }

        pos = tokens.size();
        return comparisons;
    }

    // nothing marks where a right side ends and the next left side begins: the longest right side wins
    private Split split(int from,
                        int to) {
        for (int at = to - 1; at > from; at--) {
            Expr right = attempt(from, at);
            Expr next = right != null ? attempt(at, to) : null;

            if (next != null) {
                return new Split(right, next);
            }
        }

        throw new SyntaxException("Cannot tell where the comparison after '" + tokens.get(from - 1).text()
                + "' ends and the next one begins");
    }

    private @Nullable Expr attempt(int from,
                                   int to) {
        try {
            return expression(tokens.subList(from, to));
        } catch (SyntaxException e) {
            return null;
        }
    }

    // Arithmetic

    private static Expr expression(List<Token> tokens) {
        ConditionParser parser = new ConditionParser(tokens);
        Expr expr = parser.sum();
        parser.expectEnd();

        return expr;
    }

    private Expr sum() {
        Expr left = product();

        for (ArithOperator op = takeAny(ADD, SUBTRACT); op != null; op = takeAny(ADD, SUBTRACT)) {
            left = new Expr.BinaryOp(left, op, product());
        }

        return left;
    }

    private Expr product() {
        Expr left = factor();

        for (ArithOperator op = takeAny(MULTIPLY, DIVIDE, MODULO); op != null; op = takeAny(MULTIPLY, DIVIDE, MODULO)) {
            left = new Expr.BinaryOp(left, op, factor());
        }

        return left;
    }

    private Expr factor() {
        if (take("-")) {
            return new Expr.BinaryOp(new Expr.Literal("0"), SUBTRACT, factor());
        }

        if (take("(")) {
            Expr inner = sum();
            expect(")");

            return inner;
        }

        Token token = next();

        return switch (token.type()) {
            case VALUE -> new Expr.Literal(token.text());
            case PLACEHOLDER -> new Expr.Placeholder(token.text());
            default -> throw new SyntaxException("Expected a value, found '" + token.text() + "'");
        };
    }

    // Cursor

    private Token peek() {
        return pos < tokens.size() ? tokens.get(pos) : END;
    }

    private Token next() {
        if (pos >= tokens.size()) {
            throw new SyntaxException("Ended unexpectedly");
        }

        return tokens.get(pos++);
    }

    private boolean take(String word) {
        if (!peek().is(word)) {
            return false;
        }

        pos++;
        return true;
    }

    private @Nullable ArithOperator takeAny(ArithOperator... wanted) {
        for (ArithOperator operator : wanted) {
            if (take(operator.symbol())) {
                return operator;
            }
        }

        return null;
    }

    private void expect(String symbol) {
        Token token = next();

        if (!token.is(symbol)) {
            throw new SyntaxException("Expected '" + symbol + "' but found '" + token.text() + "'");
        }
    }

    private void expectEnd() {
        if (pos < tokens.size()) {
            throw new SyntaxException("Unexpected trailing content near '" + tokens.get(pos).text() + "'");
        }
    }

    private static Condition.Operator operator(Token token) {
        if (token.type() != Type.COMPARISON) {
            throw new SyntaxException("Expected a comparison operator, found '" + token.text() + "'");
        }

        return Condition.Operator.at(token.text(), 0);
    }

    // Lexing

    private static List<Token> tokenize(String input) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;

        while (i < input.length()) {
            char c = input.charAt(i);

            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }

            Condition.Operator comparison = Condition.Operator.at(input, i);
            Token token;
            int end;

            if (c == '%') {
                end = input.indexOf('%', i + 1) + 1;

                if (end == 0) {
                    throw new SyntaxException("Unterminated placeholder in: " + input);
                }

                token = new Token(Type.PLACEHOLDER, input.substring(i + 1, end - 1));
            } else if (comparison != null) {
                end = i + comparison.symbol().length();
                token = new Token(Type.COMPARISON, comparison.symbol());
            } else if ("()+-*/".indexOf(c) >= 0) {
                end = i + 1;
                token = new Token(Type.SYMBOL, String.valueOf(c));
            } else if (isWordChar(c)) {
                end = wordEnd(input, i);
                token = new Token(Type.VALUE, input.substring(i, end));
            } else {
                throw new SyntaxException("Unexpected character '" + c + "' in: " + input);
            }

            tokens.add(token);
            i = end;
        }

        return tokens;
    }

    // a number ends at '-' or '/', so that '5-3' subtracts. Anything else, such as '30d' or 'a-b', is one word
    private static int wordEnd(String input,
                               int start) {
        int end = start;

        while (end < input.length() && (Character.isDigit(input.charAt(end)) || input.charAt(end) == '.')) {
            end++;
        }

        boolean number = end > start && (end == input.length()
                || !(Character.isLetter(input.charAt(end)) || "_:".indexOf(input.charAt(end)) >= 0));

        while (!number && end < input.length() && isWordChar(input.charAt(end))) {
            end++;
        }

        return end;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || "_.:/-".indexOf(c) >= 0;
    }

    public static final class SyntaxException extends RuntimeException {

        public SyntaxException(String message) {
            super(message);
        }
    }
}