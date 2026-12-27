package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.condition.ExprEvaluator;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Grid;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog.INPUT_PREFIX;

// the placeholders a part of a dialog is settled with, which resolve its tiers and read its numbers
record DialogScope(Player viewer,
                   String guiId,
                   Map<String, String> placeholders,
                   ConditionEvaluator conditions,
                   Consumer<String> warn) {

    // with what the inputs hold, as '%input_<key>%'
    DialogScope withInputs(Map<String, String> values) {
        Map<String, String> merged = new HashMap<>(placeholders);
        values.forEach((key, value) -> merged.put(INPUT_PREFIX + key, value));

        return with(merged);
    }

    DialogScope and(Map<String, String> vars) {
        if (vars.isEmpty()) {
            return this;
        }

        Map<String, String> merged = new HashMap<>(placeholders);
        merged.putAll(vars);

        return with(merged);
    }

    String apply(String text) {
        return Placeholders.apply(viewer, text, placeholders);
    }

    @Nullable String applyNullable(@Nullable String text) {
        return text != null ? apply(text) : null;
    }

    // a number or arithmetic, once its placeholders are filled. Null when it is neither
    @Nullable Double number(@Nullable String raw) {
        if (raw == null) {
            return null;
        }

        // counters are filled the way the pack writer fills them, so both agree on where a copy is
        double value = ExprEvaluator.calculate(apply(Grid.fill(raw, placeholders)));
        return Double.isFinite(value) ? value : null;
    }

    // the whole numbers of a '[x, y]' field. Empty when it isn't written or one of them isn't a number
    List<Integer> numbers(@Nullable List<String> raw) {
        if (raw == null) {
            return List.of();
        }

        List<Integer> numbers = new ArrayList<>(raw.size());

        for (String value : raw) {
            Double number = number(value);

            if (number == null) {
                warn.accept("'" + value + "' in GUI '" + guiId + "' isn't a number");
                return List.of();
            }

            numbers.add((int) Math.round(number));
        }

        return numbers;
    }

    Props resolve(Tiered tiered) {
        Function<String, String> resolver = Placeholders.resolver(viewer, placeholders);
        return tiered.resolve(required -> conditions.evaluate(required, resolver));
    }

    private DialogScope with(Map<String, String> merged) {
        return new DialogScope(viewer, guiId, merged, conditions, warn);
    }
}