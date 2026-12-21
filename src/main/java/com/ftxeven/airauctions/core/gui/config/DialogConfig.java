package com.ftxeven.airauctions.core.gui.config;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

// the 'dialog' section of a GUI: its shape, and the named body entries, inputs and buttons on it. Every entry keeps
// the props it was written with and its 'priority', and is resolved against placeholders each time the dialog is shown
public record DialogConfig(Type type,
                           int columns,
                           Map<String, Body> body,
                           Map<String, Input> inputs,
                           Map<String, Tiered> buttons,
                           @Nullable Tiered exit
) {
    public static final int DEFAULT_COLUMNS = 2;

    // What a dialog template may hold
    public static final Set<String> KEYS = Set.of("type", "columns", "body", "inputs", "buttons", "exit", "template");

    public DialogConfig {
        body = frozen(body);
        inputs = frozen(inputs);
        buttons = frozen(buttons);
    }

    private static <T> Map<String, T> frozen(Map<String, T> map) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    // A value without placeholders: the same however many times the dialog is shown
    public static boolean literal(String value) {
        return value.indexOf('%') < 0;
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
        ITEM
    }

    public enum ControlType {
        TEXT,
        BOOLEAN,
        SELECT,
        SLIDER
    }

    public enum NumberKind
    {INTEGER,
        DOUBLE
    }

    public record Body(BodyType type,
                       Tiered tiered) {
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