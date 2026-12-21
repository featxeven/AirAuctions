package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.gui.render.Lines;
import com.ftxeven.airauctions.util.Placeholders;
import com.ftxeven.airauctions.util.Scheduler;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

// every '[key]' there is, and how lines of them run: flags decide which lines apply, [requirement] can stop the
// rest, [delay] runs a line later, and an awaited action holds up the lines after it
public final class Actions {

    private static final String CONFIRM_PREFIX = "confirm:";
    private static final CompletableFuture<Boolean> PROCEED = CompletableFuture.completedFuture(true);
    private static final CompletableFuture<Boolean> STOP = CompletableFuture.completedFuture(false);
    private static final Line INVALID = new Line("", "");

    private record Line(String key, String args) {
    }

    private final Map<String, Action> actions = new ConcurrentHashMap<>();
    private final Map<String, Action> gates = new ConcurrentHashMap<>();
    private final Map<String, Line> parsed = new ConcurrentHashMap<>();
    private final ConditionEvaluator conditions;
    private final Logger logger;

    public Actions(ConditionEvaluator conditions, Logger logger) {
        this.conditions = conditions;
        this.logger = logger;
    }

    // Registration

    public Actions register(String key,
                            Action action) {
        actions.put(key, action);
        return this;
    }

    // '[key]' runs 'action', '[confirm:key]' runs 'gate' (what asks for confirmation first)
    public Actions registerConfirmable(String key,
                                       Action action,
                                       Action gate) {
        actions.put(key, action);
        gates.put(key, gate);
        return this;
    }

    public @Nullable Action resolve(String key) {
        return key.startsWith(CONFIRM_PREFIX) ? gates.get(key.substring(CONFIRM_PREFIX.length())) : actions.get(key);
    }

    // Running

    // Runs 'lines', and redraws the screen once anything that had to be waited for is done
    public void run(List<String> lines,
                    ActionContext context) {
        CompletableFuture<Void> done = start(lines, context);

        if (!done.isDone()) {
            done.thenRun(() -> redraw(context));
        }
    }

    // Runs 'lines' and leaves what is shown afterwards to the caller. Completes on the viewer's thread.
    public CompletableFuture<Void> start(List<String> lines,
                                         ActionContext context) {
        Function<String, String> flags = snapshot(context);
        List<Optional<String>> gated = lines.stream().map(line -> Lines.apply(line, flags)).toList();
        CompletableFuture<Void> done = new CompletableFuture<>();

        runFrom(gated, 0, context, done);

        return done;
    }

    private void runFrom(List<Optional<String>> gated,
                         int from,
                         ActionContext context,
                         CompletableFuture<Void> done) {
        for (int i = from; i < gated.size(); i++) {
            CompletableFuture<Boolean> step = step(gated.get(i), context);

            if (!step.isDone()) {
                int next = i + 1;

                Scheduler.continueOn(context.viewer(), step, (proceed, error) -> {
                    if (error == null && Boolean.FALSE.equals(proceed)) {
                        done.complete(null);
                    } else {
                        runFrom(gated, next, context, done);
                    }
                });
                return;
            }

            if (!step.join()) {
                break;
            }
        }

        done.complete(null);
    }

    // Completes with whether the lines after this one should run
    private CompletableFuture<Boolean> step(Optional<String> gated,
                                            ActionContext context) {
        if (gated.isEmpty()) {
            return PROCEED;
        }

        Line line = parsed.computeIfAbsent(gated.get(), this::parse);

        return switch (line.key()) {
            case "" -> PROCEED;
            case "requirement" ->
                    conditions.evaluate(line.args(), context.placeholderResolver()) ? PROCEED : STOP;
            case "delay" -> {
                delay(line.args(), context);
                yield PROCEED;
            }
            default -> invoke(line, context);
        };
    }

    private CompletableFuture<Boolean> invoke(Line line,
                                              ActionContext context) {
        Action action = resolve(line.key());

        if (action == null) {
            logger.warning("Unknown action '[" + line.key() + "]' " + where(context));
            return PROCEED;
        }

        try {
            return action.start(context, line.args()).handle((ignored, failure) -> {
                if (failure != null) {
                    failed(line, context, failure);
                }

                return true;
            });
        } catch (Exception e) {
            failed(line, context, e);
            return PROCEED;
        }
    }

    private Line parse(String raw) {
        String trimmed = raw.trim();
        int close = trimmed.startsWith("[") ? trimmed.indexOf(']') : -1;

        if (close < 0) {
            logger.warning("Malformed action '" + raw + "' - expected it to start with '[key]'");
            return INVALID;
        }

        return new Line(
                trimmed.substring(1, close).trim().toLowerCase(Locale.ROOT),
                trimmed.substring(close + 1).trim()
        );
    }

    // [delay] ticks [action]
    private void delay(String args,
                       ActionContext context) {
        int space = args.indexOf(' ');
        String ticks = space < 0 ? "" : args.substring(0, space).trim();

        if (!ticks.matches("-?\\d{1,18}")) {
            logger.warning("Malformed [delay] action " + where(context) + " - expected 'ticks [action]'");
            return;
        }

        String later = args.substring(space + 1).trim();

        Scheduler.runEntityLater(context.viewer(), () ->
                Scheduler.continueOn(
                        context.viewer(),
                        step(Lines.apply(later, snapshot(context)), context),
                        (proceed, error) -> redraw(context)
                ), Math.max(1, Long.parseLong(ticks)));
    }

    private void failed(Line line,
                        ActionContext context,
                        Throwable failure) {
        logger.log(Level.WARNING, "Action '[" + line.key() + "]' failed " + where(context), failure);
    }

    private static String where(ActionContext context) {
        return "on item '" + context.itemKey() + "' in GUI '" + context.guiId() + "'";
    }

    private static void redraw(ActionContext context) {
        context.manager().redrawIfCurrent(context.viewer(), context.session());
    }

    // each flag is asked once per run
    private static Function<String, String> snapshot(ActionContext context) {
        Function<String, String> resolver = context.flagResolver();
        Map<String, String> cache = new HashMap<>();

        return key -> cache.computeIfAbsent(key,
                k -> resolver.apply(Placeholders.apply(context.viewer(), k, context.placeholders())));
    }
}