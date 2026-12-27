package com.ftxeven.airauctions.core.gui.config;

import com.ftxeven.airauctions.core.condition.ExprEvaluator;
import org.jetbrains.annotations.Nullable;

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

    // the whole numbers of a written '[x, y]'. Empty when it isn't written or one of them isn't a number
    public static List<Integer> numbers(@Nullable List<String> values) {
        if (values == null) {
            return List.of();
        }

        List<Integer> numbers = new ArrayList<>(values.size());

        for (String value : values) {
            double number = ExprEvaluator.calculate(value);

            if (!Double.isFinite(number)) {
                return List.of();
            }

            numbers.add((int) Math.round(number));
        }

        return numbers;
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

    public enum NumberKind {
        INTEGER,
        DOUBLE
    }

    // how a canvas layer's text sits in its box, or around its position when it has none
    public enum Align {
        LEFT,
        CENTER,
        RIGHT
    }

    // the columns and rows of a 'repeat', and the counters its copies fill in: %index%, %column% and %row%, with those
    // of a repeat around it as %parent_<name>%
    public record Grid(int columns,
                       int rows) {

        // the only placeholders whose values are known on load
        private static final Pattern COUNTER = Pattern.compile("[%{]((?:parent_)*(?:index|column|row))[%}]");

        // null when the element isn't repeated
        public static @Nullable Grid of(List<Integer> repeat) {
            if (repeat.isEmpty()) {
                return null;
            }

            return new Grid(
                    Math.clamp(repeat.getFirst(), 0, MAX_COPIES),
                    repeat.size() < 2 ? 1 : Math.clamp(repeat.get(1), 0, MAX_COPIES));
        }

        public static int sizeOf(@Nullable Grid grid) {
            return grid != null ? grid.size() : 1;
        }

        // how many copies a literal 'repeat' makes
        public static int copies(@Nullable List<String> literals) {
            return sizeOf(of(numbers(literals)));
        }

        // 'value' with the counters 'counters' holds filled in
        public static String fill(String value, Map<String, String> counters) {
            return COUNTER.matcher(value).replaceAll(match ->
                    Matcher.quoteReplacement(counters.getOrDefault(match.group(1), match.group())));
        }

        // whether 'value' depends on nothing but where a copy is among its repeats
        public static boolean counted(String value) {
            return literal(COUNTER.matcher(value).replaceAll("0"));
        }

        public int size() {
            return Math.min(columns * rows, MAX_COPIES);
        }

        public int column(int copy) {
            return copy % columns;
        }

        public int row(int copy) {
            return copy / columns;
        }

        // adds the counters of copy 'copy'. Those of a repeat around it move to '%parent_<name>%', and so on out
        public void count(Map<String, String> counters, int copy) {
            push(counters, "index", copy + 1);
            push(counters, "column", column(copy) + 1);
            push(counters, "row", row(copy) + 1);
        }

        private static void push(Map<String, String> counters, String name, int number) {
            String pushed = String.valueOf(number);

            for (String key = name; pushed != null; key = "parent_" + key) {
                pushed = counters.put(key, pushed);
            }
        }
    }

    // 'layers' is only filled for a CANVAS
    public record Body(BodyType type,
                       Tiered tiered,
                       Map<String, LayerConfig> layers) {
        public Body {
            layers = frozen(layers);
        }

        // every layer, however deep
        public Stream<LayerConfig> walk() {
            return layers.values().stream().flatMap(LayerConfig::walk);
        }
    }

    // one layer of a canvas. 'drawsItem' and 'copies' are the most any tier does, so that every real item has its own
    // body under the canvas
    public record LayerConfig(Tiered tiered,
                              Map<String, LayerConfig> layers,
                              boolean drawsItem,
                              int copies) {
        public LayerConfig {
            layers = frozen(layers);
        }

        // the real items one copy can show, what is inside it included
        public int itemsPerCopy() {
            return (drawsItem ? 1 : 0) + items(layers);
        }

        // the real items every copy of 'layers' can show
        public static int items(Map<String, LayerConfig> layers) {
            return layers.values().stream().mapToInt(layer -> layer.copies * layer.itemsPerCopy()).sum();
        }

        // the most layers 'layers' can put on a canvas. Stops just past the limit, so that it can't overflow
        public static int count(Map<String, LayerConfig> layers) {
            long total = 0;

            for (LayerConfig layer : layers.values()) {
                total += layer.copies * (1L + count(layer.layers));

                if (total > MAX_COPIES) {
                    return MAX_COPIES + 1;
                }
            }

            return (int) total;
        }

        private Stream<LayerConfig> walk() {
            return Stream.concat(Stream.of(this), layers.values().stream().flatMap(LayerConfig::walk));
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