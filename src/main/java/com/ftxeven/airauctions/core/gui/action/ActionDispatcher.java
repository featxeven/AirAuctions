package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.gui.flag.FlagGate;
import com.ftxeven.airauctions.util.Placeholders;
import com.ftxeven.airauctions.util.Scheduler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Level;

public final class ActionDispatcher {

    private static final String CONFIRM_PREFIX = "confirm:";
    private static final CompletableFuture<Boolean> PROCEED = CompletableFuture.completedFuture(true);
    private static final CompletableFuture<Boolean> STOP = CompletableFuture.completedFuture(false);

    private final ActionRegistry registry;
    private final ActionParser parser;
    private final ConditionEvaluator conditions;
    private final FlagGate flags;

    public ActionDispatcher(ActionRegistry registry,
                            ActionParser parser,
                            ConditionEvaluator conditions,
                            FlagGate flags) {
        this.registry = registry;
        this.parser = parser;
        this.conditions = conditions;
        this.flags = flags;
    }

    public void run(List<String> lines,
                    ActionContext context) {
        Function<String, String> snapshot = snapshot(context);
        List<Optional<String>> gates = new ArrayList<>(lines.size());

        for (String raw : lines) {
            gates.add(flags.apply(raw, snapshot));
        }

        runFrom(gates, 0, context, false);
    }

    private void runFrom(List<Optional<String>> gated,
                         int from,
                         ActionContext context,
                         boolean resumed) {
        for (int i = from; i < gated.size(); i++) {
            CompletableFuture<Boolean> step = runOne(gated.get(i), context);
            if (!step.isDone()) {
                int next = i + 1;
                Scheduler.continueOn(context.viewer(), step, (proceeded, error) -> runFrom(gated, next, context, true));
                return;
            }

            if (!step.join()) {
                break;
            }
        }

        if (resumed) {
            redraw(context);
        }
    }

    private CompletableFuture<Boolean> runOne(Optional<String> gated,
                                              ActionContext context) {
        if (gated.isEmpty()) {
            return PROCEED;
        }

        ActionParser.ParsedAction parsed = parser.parse(gated.get());
        if (!parsed.isValid()) {
            return PROCEED;
        }

        if (parsed.key().equals("requirement")) {
            return conditions.evaluate(parsed.args(), context.placeholderResolver()) ? PROCEED : STOP;
        }

        if (parsed.key().equals("delay")) {
            dispatchDelayed(parsed.args(), context);
            return PROCEED;
        }

        ActionRegistry.Handler handler = resolveHandler(parsed.key());
        if (handler == null) {
            context.logger().warning("Unknown action '[" + parsed.key() + "]' on item '" + context.itemKey()
                    + "' in GUI '" + context.guiId() + "'");
            return PROCEED;
        }

        try {
            return handler.start(context, parsed.args()).handle((ignored, failure) -> {
                if (failure != null) {
                    warnFailed(context, parsed.key(), failure);
                }
                return true;
            });
        } catch (Exception e) {
            warnFailed(context, parsed.key(), e);
            return PROCEED;
        }
    }

    private void warnFailed(ActionContext context,
                            String key, Throwable failure) {
        context.logger().log(Level.WARNING, "Action '[" + key + "]' failed on item '" + context.itemKey()
                + "' in GUI '" + context.guiId() + "'", failure);
    }

    private @Nullable ActionRegistry.Handler resolveHandler(String key) {
        return key.startsWith(CONFIRM_PREFIX) ? registry.confirmGate(key.substring(CONFIRM_PREFIX.length())) : registry.get(key);
    }

    private void dispatchDelayed(String args,
                                 ActionContext context) {
        int space = args.indexOf(' ');
        if (space < 0) {
            context.logger().warning("Malformed [delay] action on item '" + context.itemKey()
                    + "' in GUI '" + context.guiId() + "' - expected 'ticks [action]'");
            return;
        }

        long ticks;
        try {
            ticks = Long.parseLong(args.substring(0, space).trim());
        } catch (NumberFormatException e) {
            context.logger().warning("Invalid delay tick count '" + args.substring(0, space)
                    + "' on item '" + context.itemKey() + "' in GUI '" + context.guiId() + "'");
            return;
        }

        String wrapped = args.substring(space + 1).trim();

        Scheduler.runEntityLater(context.viewer(), () ->
                Scheduler.continueOn(context.viewer(), runOne(flags.apply(wrapped, snapshot(context)), context),
                        (proceeded, error) -> redraw(context)), Math.max(1, ticks));
    }

    private static void redraw(ActionContext context) {
        context.manager().redrawIfCurrent(context.viewer(), context.session());
    }

    private static Function<String, String> snapshot(ActionContext context) {
        Function<String, String> resolver = context.flagResolver();
        Map<String, String> cache = new HashMap<>();
        return key -> cache.computeIfAbsent(key,
                k -> resolver.apply(Placeholders.apply(context.viewer(), k, context.placeholders())));
    }
}