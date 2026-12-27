package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog.Input;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static com.ftxeven.airauctions.core.gui.config.Schemas.*;

// works out what each input is and holds, from its props and what it held when last shown or answered
final class InputResolver {

    private static final int INPUT_WIDTH = 200;
    private static final int DEFAULT_MAX_LENGTH = 32;
    private static final int SLIDER_DECIMALS = 2; // at least, of one without a 'step'
    private static final int MAX_DECIMALS = 6;

    // 'drawn' leaves out the hidden ones, 'values' has every input
    record Inputs(List<Input> drawn,
                  Map<String, String> values) {
    }

    private record Outcome(@Nullable Input input,
                           String value) {
    }

    private InputResolver() {
    }

    static Inputs resolve(DialogConfig config,
                          DialogScope base,
                          Map<String, String> carried) {
        DialogScope tiers = tierScope(config, base, carried);
        List<Input> drawn = new ArrayList<>();
        Map<String, String> values = new LinkedHashMap<>();

        config.inputs().forEach((key, input) -> {
            Outcome outcome = read(key, input.type(), tiers.resolve(input.tiered()), base, carried, true);

            values.put(key, outcome.value());

            if (outcome.input() != null) {
                drawn.add(outcome.input());
            }
        });

        return new Inputs(drawn, values);
    }

    // what an input's own conditions see: every input as it is without its tiers
    private static DialogScope tierScope(DialogConfig config,
                                         DialogScope base,
                                         Map<String, String> carried) {
        if (config.inputs().values().stream().noneMatch(input -> input.tiered().hasTiers())) {
            return base;
        }

        Map<String, String> seeds = new LinkedHashMap<>();

        config.inputs().forEach((key, input) ->
                seeds.put(key, read(key, input.type(), input.tiered().base(), base, carried, false).value()));

        return base.withInputs(seeds);
    }

    private static Outcome read(String key,
                                DialogConfig.ControlType type,
                                Props props,
                                DialogScope scope,
                                Map<String, String> carried,
                                boolean report) {
        boolean hidden = props.is(HIDDEN);
        String previous = hidden ? null : carried.get(key);

        return switch (type) {
            case TEXT -> text(key, props, hidden, scope, previous);
            case BOOLEAN -> bool(key, props, hidden, scope, previous);
            case SELECT -> select(key, props, hidden, scope, previous);
            case SLIDER -> slider(key, props, hidden, scope, previous, report);
        };
    }

    private static Outcome text(String key,
                                Props props,
                                boolean hidden,
                                DialogScope scope,
                                @Nullable String previous) {
        DialogConfig.Multiline multiline = props.get(InputFields.MULTILINE);
        boolean multi = multiline != null;
        Integer maxLines = multi ? multiline.maxLines() : null;
        Integer height = multi ? multiline.height() : null;
        int maxLength = props.get(InputFields.MAX_LENGTH, DEFAULT_MAX_LENGTH);
        String initial = props.get(InputFields.INITIAL);

        String source = previous != null ? previous : initial != null ? scope.apply(initial) : "";
        String value = Input.Text.clean(source, multi, maxLines, maxLength);

        if (hidden) {
            return new Outcome(null, value);
        }

        return new Outcome(
                new Input.Text(
                        key,
                        props.get(LABEL, ""),
                        !Boolean.FALSE.equals(props.get(InputFields.LABEL_VISIBLE)),
                        props.get(WIDTH, INPUT_WIDTH),
                        value,
                        maxLength,
                        multi,
                        maxLines,
                        height,
                        validation(props.get(InputFields.VALIDATE), scope)
                ),
                value
        );
    }

    private static Outcome bool(String key,
                                Props props,
                                boolean hidden,
                                DialogScope scope,
                                @Nullable String previous) {
        String onTrue = props.get(InputFields.ON_TRUE, "true");
        String onFalse = props.get(InputFields.ON_FALSE, "false");
        String initial = props.get(InputFields.INITIAL);

        // Anything but 'true' from a placeholder counts as unchecked
        boolean checked = previous != null
                ? previous.equals(onTrue)
                : initial != null && "true".equalsIgnoreCase(scope.apply(initial).trim());

        String value = checked ? onTrue : onFalse;

        return new Outcome(
                hidden ? null : new Input.Bool(key, props.get(LABEL, ""), checked, onTrue, onFalse),
                value
        );
    }

    private static Outcome select(String key,
                                  Props props,
                                  boolean hidden,
                                  DialogScope scope,
                                  @Nullable String previous) {
        Map<String, String> options = props.get(InputFields.OPTIONS, Map.of());
        String first = options.keySet().iterator().next();
        String initialText = props.get(InputFields.INITIAL);
        String initial = initialText != null ? scope.apply(initialText).trim() : first;

        if (!options.containsKey(initial)) {
            initial = first;
        }

        String selected = previous != null && options.containsKey(previous) ? previous : initial;

        if (hidden) {
            return new Outcome(null, selected);
        }

        return new Outcome(
                new Input.Select(
                        key,
                        props.get(LABEL, ""),
                        !Boolean.FALSE.equals(props.get(InputFields.LABEL_VISIBLE)),
                        props.get(WIDTH, INPUT_WIDTH),
                        options,
                        selected
                ),
                selected
        );
    }

    private static Outcome slider(String key,
                                  Props props,
                                  boolean hidden,
                                  DialogScope scope,
                                  @Nullable String previous,
                                  boolean report) {
        Double min = scope.number(props.get(InputFields.MIN));
        Double max = scope.number(props.get(InputFields.MAX));
        Double initial = scope.number(props.get(InputFields.INITIAL));

        if (hidden) {
            Double value = initial != null ? initial : min;
            // as written: no step applies to what nobody slides
            return new Outcome(null, value != null ? Input.Slider.format(value, scale(value)) : "");
        }

        if (min == null || max == null) {
            if (report) {
                scope.warn().accept("The 'min' or 'max' of slider '" + key + "' in GUI '" + scope.guiId()
                        + "' isn't a number, it won't be shown");
            }

            return new Outcome(null, "");
        }

        if (max < min) {
            return new Outcome(null, "");
        }

        Double step = step(key, props.get(InputFields.STEP), scope, report);

        // a value is 'min' plus whole steps, so both say how many places it can have
        int decimals = step != null
                ? Math.max(scale(min), scale(step))
                : Math.max(SLIDER_DECIMALS, Math.max(scale(min), scale(max)));

        if (max.doubleValue() == min.doubleValue()) {
            return new Outcome(null, Input.Slider.format(min, decimals));
        }

        Double carried = number(previous);
        Double source = carried != null ? carried : initial;

        double start = source != null
                ? Input.Slider.snap(source, min, max, step, decimals)
                : step != null
                  ? min
                  : Input.Slider.snap((min + max) / 2, min, max, null, decimals);

        return new Outcome(
                new Input.Slider(
                        key,
                        props.get(LABEL, ""),
                        props.get(WIDTH, INPUT_WIDTH),
                        props.get(InputFields.LABEL_FORMAT),
                        min,
                        max,
                        step,
                        decimals,
                        start
                ),
                Input.Slider.format(start, decimals)
        );
    }

    private static @Nullable Double step(String key,
                                         @Nullable String raw,
                                         DialogScope scope,
                                         boolean report) {
        if (raw == null) {
            return null;
        }

        Double step = scope.number(raw);

        if (step != null && step > 0) {
            return step;
        }

        if (report) {
            scope.warn().accept("The 'step' of slider '" + key + "' in GUI '" + scope.guiId()
                    + "' isn't a positive number, ignoring it");
        }

        return null;
    }

    // the decimal places of 'value'
    private static int scale(double value) {
        return Math.clamp(BigDecimal.valueOf(value).stripTrailingZeros().scale(), 0, MAX_DECIMALS);
    }

    // a value the slider held before
    private static @Nullable Double number(@Nullable String text) {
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

    private static Input.@Nullable Validation validation(DialogConfig.@Nullable Validate validate,
                                                         DialogScope scope) {
        if (validate == null) {
            return null;
        }

        Pattern pattern = null;
        boolean broken = false;

        if (validate.pattern() != null) {
            try {
                pattern = Pattern.compile(scope.apply(validate.pattern()));
            } catch (PatternSyntaxException e) {
                broken = true;
            }
        }

        return new Input.Validation(
                validate.required(),
                pattern,
                broken,
                validate.number(),
                bound(validate.min(), "min", scope),
                bound(validate.max(), "max", scope),
                validate.error() // filled when it is shown, once
        );
    }

    private static @Nullable Double bound(@Nullable String raw,
                                          String name,
                                          DialogScope scope) {
        if (raw == null) {
            return null;
        }

        Double bound = scope.number(raw);

        if (bound == null) {
            scope.warn().accept("The '" + name + "' of a validation in GUI '" + scope.guiId()
                    + "' isn't a number, ignoring it");
        }

        return bound;
    }
}