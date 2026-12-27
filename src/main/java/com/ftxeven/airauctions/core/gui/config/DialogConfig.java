package com.ftxeven.airauctions.core.gui.config;

import com.ftxeven.airauctions.core.condition.ExprEvaluator;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// the 'dialog' section of a GUI: its shape, and the named body entries, inputs and buttons on it. Every entry keeps
// the props it was written with and its 'priority', and is resolved against placeholders each time the dialog is shown
public record DialogConfig(Type type,
                           int columns,
                           Map<String, List<String>> state,
                           Map<String, Body> body,
                           Map<String, Input> inputs,
                           Map<String, Tiered> buttons,
                           @Nullable Tiered exit
) {
    public static final int DEFAULT_COLUMNS = 2;

    // the most copies one 'repeat' makes, and the most layers on one canvas
    public static final int MAX_COPIES = 1000;

    // What a dialog template may hold
    public static final Set<String> KEYS = Set.of(
            "type", "columns", "state", "body", "inputs", "buttons", "exit", "template");

    // '%key%', or '{key}' spliced into another. Neither the '{3}' nor the '\p{L}' of a regex is one
    private static final Pattern PLACEHOLDER = Pattern.compile("%|(?<!\\\\[pP])\\{[A-Za-z_][A-Za-z0-9_]*}");

    // the counters of a copy and of those around it: the only placeholders whose values are known on load
    private static final Pattern COUNTER = Pattern.compile("[%{]((?:parent_)*(?:index|column|row))[%}]");

    public DialogConfig {
        state = frozen(state);
        body = frozen(body);
        inputs = frozen(inputs);
        buttons = frozen(buttons);
    }

    private static <T> Map<String, T> frozen(Map<String, T> map) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    // where a session keeps a state value, as navigation params ('state:<key>:<value>') write it
    public static String stateAttribute(String key) {
        return "state-" + key;
    }

    // 'current' when it is one of the values of 'key', otherwise the first
    public String state(String key, @Nullable String current) {
        List<String> values = state.get(key);

        return current != null && values.contains(current) ? current : values.getFirst();
    }

    // A value without placeholders: the same however many times the dialog is shown
    public static boolean literal(String value) {
        return !PLACEHOLDER.matcher(value).find();
    }

    // 'value' with the counters 'vars' holds filled in
    public static String fill(String value, Map<String, String> vars) {
        return COUNTER.matcher(value).replaceAll(match ->
                Matcher.quoteReplacement(vars.getOrDefault(match.group(1), match.group())));
    }

    // whether 'value' depends on nothing but where a copy is among its repeats
    public static boolean counted(String value) {
        return literal(COUNTER.matcher(value).replaceAll("0"));
    }

    // A plain number, written or typed
    public static @Nullable Double number(@Nullable String text) {
        if (text == null) {
            return null;
        }

        try {
            double value = new BigDecimal(text.trim()).doubleValue();
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // the whole numbers of literal values, such as a written '[x, y]'. Empty when there are none
    public static List<Integer> numbers(@Nullable List<String> literals) {
        return literals == null ? List.of() : literals.stream()
                                              .map(value -> (int) Math.round(ExprEvaluator.calculate(value)))
                                              .toList();
    }

    // how many copies a literal 'repeat' makes
    public static int copies(@Nullable List<String> repeat) {
        Grid grid = Grid.of(numbers(repeat));

        return grid != null ? grid.size() : 1;
    }

    public enum Type {
        NOTICE,
        CONFIRMATION,
        MULTI_ACTION
    }

    public enum BodyType {
        TEXT,
        ITEM,
        CANVAS
    }

    public enum ControlType {
        TEXT,
        BOOLEAN,
        SELECT,
        SLIDER
    }

    public enum NumberKind
    {
        INTEGER,
        DOUBLE
    }

    // how a canvas layer's text sits in its box, or around its position when it has none
    public enum Align {
        LEFT,
        CENTER,
        RIGHT
    }

    // the columns and rows a 'repeat' asks for
    public record Grid(int columns,
                       int rows) {

        // null when the element isn't repeated
        public static @Nullable Grid of(List<Integer> repeat) {
            if (repeat.isEmpty()) {
                return null;
            }

            return new Grid(
                    Math.clamp(repeat.getFirst(), 0, MAX_COPIES),
                    repeat.size() < 2 ? 1 : Math.clamp(repeat.get(1), 0, MAX_COPIES));
        }

        public int size() {
            return Math.min(columns * rows, MAX_COPIES);
        }

        // the counters of copy 'copy'. Those of a repeat around it move to '%parent_<name>%', and so on out
        public void count(Map<String, String> vars, int copy) {
            push(vars, "index", copy + 1);
            push(vars, "column", copy % columns + 1);
            push(vars, "row", copy / columns + 1);
        }

        private static void push(Map<String, String> vars, String name, int number) {
            String pushed = String.valueOf(number);

            for (String key = name; pushed != null; key = "parent_" + key) {
                pushed = vars.put(key, pushed);
            }
        }
    }

    // 'layers' is only filled for a CANVAS
    public record Body(BodyType type,
                       Tiered tiered,
                       Map<String, Layer> layers) {
        public Body {
            layers = frozen(layers);
        }

        // every layer, however deep
        public Stream<Layer> walk() {
            return layers.values().stream().flatMap(Layer::walk);
        }
    }

    // 'drawsItem' and 'copies' are the most any tier does, so that every real item has its own body under the canvas
    public record Layer(Tiered tiered,
                        Map<String, Layer> layers,
                        boolean drawsItem,
                        int copies) {
        public Layer {
            layers = frozen(layers);
        }

        // the real items one copy can show, what is inside it included
        public int itemsPerCopy() {
            return (drawsItem ? 1 : 0) + items(layers);
        }

        // the real items every copy of 'layers' can show
        public static int items(Map<String, Layer> layers) {
            return layers.values().stream().mapToInt(layer -> layer.copies * layer.itemsPerCopy()).sum();
        }

        private Stream<Layer> walk() {
            return Stream.concat(Stream.of(this), layers.values().stream().flatMap(Layer::walk));
        }
    }

    public record Input(ControlType type,
                        Tiered tiered) {
    }

    public record Description(@Nullable List<String> text,
                              @Nullable Integer width
    ) implements Props.Texts {
        @Override
        public void texts(Consumer<String> sink) {
            if (text != null) {
                text.forEach(sink);
            }
        }
    }

    // written under 'multiline': its presence turns multi-line prompt on.
    public record Multiline(@Nullable Integer maxLines,
                            @Nullable Integer height
    ) {
    }

    public record Validate(boolean required,
                           @Nullable String pattern,
                           @Nullable NumberKind number,
                           @Nullable String min,
                           @Nullable String max,
                           String error
    ) implements Props.Texts {
        @Override
        public void texts(Consumer<String> sink) {
            Stream.of(pattern, min, max, error).filter(Objects::nonNull).forEach(sink);
        }
    }
}