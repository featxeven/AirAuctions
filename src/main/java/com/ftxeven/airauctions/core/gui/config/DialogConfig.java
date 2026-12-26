package com.ftxeven.airauctions.core.gui.config;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;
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

    public record Layer(Tiered tiered,
                        Map<String, Layer> layers) {
        public Layer {
            layers = frozen(layers);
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