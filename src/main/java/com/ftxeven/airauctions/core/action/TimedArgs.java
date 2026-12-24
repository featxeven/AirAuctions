package com.ftxeven.airauctions.core.action;

import com.ftxeven.airauctions.core.condition.ExprEvaluator;
import com.ftxeven.airauctions.core.gui.action.ActionArgs;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// "'text' <name:value> ...", how titles and boss bars are written. Without quotes, everything is the text, as written
public record TimedArgs(String text,
                        Map<String, String> params) {

    private static final Pattern PARAM = Pattern.compile("<([a-zA-Z]+):([^>]*)>");

    public static TimedArgs read(String args) {
        String quoted = args.stripLeading();
        int close = quoted.startsWith("'") ? ActionArgs.closingQuoteIndex(quoted, 0) : -1;

        if (close < 0) {
            return new TimedArgs(args, Map.of());
        }

        Map<String, String> params = new HashMap<>();
        Matcher matcher = PARAM.matcher(quoted.substring(close + 1));

        while (matcher.find()) {
            params.put(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2));
        }

        return new TimedArgs(ActionArgs.unescape(quoted.substring(1, close)), params);
    }

    // names are lower case
    public String get(String name,
                      String fallback) {
        return params.getOrDefault(name, fallback);
    }

    public double number(String name,
                         ActionScope scope,
                         double fallback) {
        String written = get(name, "");
        double value = written.isEmpty()
                ? Double.NaN
                : ExprEvaluator.parseNumber(scope.resolve(written).trim());

        return Double.isFinite(value) ? value : fallback;
    }

    // a time in ticks, from the unit the run writes it in
    public String ticks(String name,
                        ActionScope scope) {
        double value = scope.ticksPerUnit() == 1 ? Double.NaN : number(name, scope, Double.NaN);

        return Double.isNaN(value)
                ? get(name, "")
                : String.valueOf(Math.round(value * scope.ticksPerUnit()));
    }
}