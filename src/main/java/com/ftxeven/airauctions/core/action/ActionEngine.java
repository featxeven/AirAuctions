package com.ftxeven.airauctions.core.action;

import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.message.Lines;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.core.util.WeightedRandom;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// every '[key]' there is for one kind of run, and how lists of them run: flags decide which lines apply,
// [requirement] can stop the rest, [delay] runs a line later, blocks choose or repeat what is inside them,
// and an awaited action holds up what comes after it
public final class ActionEngine<C extends ActionScope> {

    // the rounds of an 'each: <name>' block, one context each
    @FunctionalInterface
    public interface Members<C> {
        CompletableFuture<List<C>> of(C context,
                                      String name);
    }

    private static final String REQUIREMENT = "requirement";
    private static final String DELAY = "delay";
    private static final int EACH_CHUNK = 100; // rounds per tick
    private static final Pattern TICKS = Pattern.compile("-?\\d{1,18}");
    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);
    private static final CompletableFuture<Boolean> PROCEED = CompletableFuture.completedFuture(true);
    private static final CompletableFuture<Boolean> STOP = CompletableFuture.completedFuture(false);
    private static final Call INVALID = new Call("", "");

    private final Map<String, ActionHandler<? super C>> actions = new ConcurrentHashMap<>();
    private final Map<String, Call> parsed = new ConcurrentHashMap<>();
    private final ConditionEvaluator conditions;
    private final Logger logger;
    private Members<C> members = (context, name) -> CompletableFuture.completedFuture(List.of());

    public ActionEngine(ConditionEvaluator conditions,
                        Logger logger) {
        this.conditions = conditions;
        this.logger = logger;
    }

    // Registration

    public void register(String key,
                         ActionHandler<? super C> action) {
        actions.put(key, action);
    }

    public void members(Members<C> members) {
        this.members = members;
    }

    public @Nullable ActionHandler<? super C> resolve(String key) {
        return actions.get(key);
    }

    // hands 'errors' every line that could never run. For once everything is registered
    public void check(ActionList list,
                      Consumer<String> errors) {
        list.walk(node -> {
            if (!(node instanceof ActionList.Line(String raw))) {
                return;
            }

            Call call = Call.target(raw);

            if (call == null) {
                errors.accept("malformed action '" + raw + "', it has to start with '[key]'");
            } else if (!knows(call.key())) {
                errors.accept("unknown action '[" + call.key() + "]'");
            }
        });
    }

    // Running

    // on the sender's thread, straight away when already there. A failed action is logged and the rest still run
    public CompletableFuture<Void> run(ActionList list,
                                       C context) {
        if (Scheduler.isTargetThread(context.sender())) {
            return walk(list, context, snapshot(context));
        }

        return CompletableFuture
                .supplyAsync(() -> walk(list, context, snapshot(context)),
                        task -> Scheduler.runTargetAware(context.sender(), task))
                .thenCompose(Function.identity());
    }

    // Internals

    // one list: its flags are settled before any of it runs
    private CompletableFuture<Void> walk(ActionList list,
                                         C context,
                                         Function<String, String> flags) {
        List<ActionList.Node> applied = list.nodes().stream()
                .flatMap(node -> node instanceof ActionList.Line(String raw)
                        ? Lines.apply(raw, flags).<ActionList.Node>map(ActionList.Line::new).stream()
                        : Stream.of(node))
                .toList();

        return sequence(applied, 0, context, node -> step(node, context, flags).exceptionally(failure -> {
            String what = node instanceof ActionList.Line(String raw) ? "'" + raw + "'" : "block";
            logger.log(Level.WARNING, "Action " + what + " failed on " + context.origin(), failure);

            return true;
        }));
    }

    // false when a [requirement] skips the rest of the list it is written in
    private CompletableFuture<Boolean> step(ActionList.Node node,
                                            C context,
                                            Function<String, String> flags) {
        return switch (node) {
            case ActionList.Line line -> perform(line.raw(), context);
            case ActionList.When when -> proceed(walk(
                    conditions.evaluate(when.conditions(), context.placeholderResolver())
                            ? when.then()
                            : when.otherwise(),
                    context,
                    flags));
            case ActionList.Random random -> {
                Function<String, String> resolver = context.placeholderResolver();
                ActionList.Branch picked = WeightedRandom.pick(
                        random.branches().stream()
                                .filter(branch -> conditions.evaluate(branch.conditions(), resolver))
                                .toList(),
                        ActionList.Branch::weight);

                yield picked != null ? proceed(walk(picked.actions(), context, flags)) : PROCEED;
            }
            case ActionList.Each each -> proceed(onSender(context, members.of(context, each.members()))
                    .thenCompose(rounds -> rounds(each.actions(), rounds, 0, context)));
        };
    }

    // a chunk per tick, so a large 'each' doesn't stall one
    private CompletableFuture<Void> rounds(ActionList list,
                                           List<C> scopes,
                                           int from,
                                           C context) {
        int to = Math.min(scopes.size(), from + EACH_CHUNK);

        return sequence(scopes.subList(from, to), 0, context, scope -> proceed(walk(list, scope, snapshot(scope))))
                .thenCompose(ignored -> to < scopes.size()
                        ? nextTick(context).thenCompose(tick -> rounds(list, scopes, to, context))
                        : DONE);
    }

    private <T> CompletableFuture<Void> sequence(List<T> items,
                                                 int from,
                                                 C context,
                                                 Function<T, CompletableFuture<Boolean>> step) {
        for (int i = from; i < items.size(); i++) {
            CompletableFuture<Boolean> result = step.apply(items.get(i));

            if (!result.isDone()) {
                int next = i + 1;

                return onSender(context, result)
                        .thenCompose(proceed -> proceed ? sequence(items, next, context, step) : DONE);
            }

            if (!result.join()) {
                break;
            }
        }

        return DONE;
    }

    private CompletableFuture<Boolean> perform(String raw,
                                               C context) {
        Call call = parsed.computeIfAbsent(raw, this::parse);

        return switch (call.key()) {
            case "" -> PROCEED;
            case REQUIREMENT ->
                    conditions.evaluate(call.args().strip(), context.placeholderResolver()) ? PROCEED : STOP;
            case DELAY -> {
                delay(call.args(), context);
                yield PROCEED;
            }
            default -> invoke(call, context);
        };
    }

    private CompletableFuture<Boolean> invoke(Call call,
                                              C context) {
        ActionHandler<? super C> action = actions.get(call.key());

        if (action == null) {
            logger.warning("Unknown action '[" + call.key() + "]' on " + context.origin());
            return PROCEED;
        }

        try {
            return action.start(context, call.args()).thenApply(ignored -> true);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private Call parse(String raw) {
        Call call = Call.read(raw);

        if (call == null) {
            logger.warning("Malformed action '" + raw + "' - expected it to start with '[key]'");
            return INVALID;
        }

        return call;
    }

    // [delay] ticks [action]
    private void delay(String args,
                       C context) {
        Call.Delayed delayed = Call.delayed(args);

        if (delayed == null || !TICKS.matcher(delayed.ticks()).matches()) {
            logger.warning("Malformed [delay] action on " + context.origin() + " - expected 'ticks [action]'");
            return;
        }

        List<String> line = List.of(delayed.line());
        long ticks = Math.max(1, Long.parseLong(delayed.ticks()));

        Scheduler.runTargetAwareLater(context.sender(),
                () -> run(ActionList.of(line), context).thenRun(context::onSettled), ticks);
    }

    // each flag is asked once per run
    private Function<String, String> snapshot(C context) {
        Function<String, String> resolver = context.flagResolver();
        Map<String, String> cache = new HashMap<>();

        return key -> cache.computeIfAbsent(key, k -> resolver.apply(context.resolve(k)));
    }

    private boolean knows(String key) {
        return key.equals(REQUIREMENT) || key.equals(DELAY) || actions.containsKey(key);
    }

    private static CompletableFuture<Boolean> proceed(CompletableFuture<Void> run) {
        return run.thenApply(ignored -> true);
    }

    // 'future', completing on the sender's thread when it has to be waited for
    private static <T> CompletableFuture<T> onSender(ActionScope context,
                                                     CompletableFuture<T> future) {
        if (future.isDone()) {
            return future;
        }

        CompletableFuture<T> back = new CompletableFuture<>();

        Scheduler.continueOn(context.sender(), future, (value, error) -> {
            if (error != null) {
                back.completeExceptionally(error);
            } else {
                back.complete(value);
            }
        });

        return back;
    }

    private static CompletableFuture<Void> nextTick(ActionScope context) {
        CompletableFuture<Void> tick = new CompletableFuture<>();
        Scheduler.runTargetAwareLater(context.sender(), () -> tick.complete(null), 1);

        return tick;
    }

    // Types

    // a '[key] args' line, taken apart
    public record Call(String key,
                       String args) {

        private record Delayed(String ticks,
                               String line) {
        }

        // what a line ends up running, behind its flags and any '[delay] N'. Null when it isn't well formed
        public static @Nullable Call target(String raw) {
            Call call = read(Lines.strip(raw.strip()));

            if (call == null || !call.key.equals(DELAY)) {
                return call;
            }

            Delayed delayed = delayed(call.args);

            return delayed != null ? target(delayed.line()) : null;
        }

        // null when it isn't '[key] ...'. The one space after ']' separates, the rest is the args, as written
        private static @Nullable Call read(String raw) {
            String line = raw.stripLeading();
            int close = line.startsWith("[") ? line.indexOf(']') : -1;

            if (close < 0) {
                return null;
            }

            int from = line.startsWith(" ", close + 1) ? close + 2 : close + 1;

            return new Call(
                    line.substring(1, close).trim().toLowerCase(Locale.ROOT),
                    line.substring(from));
        }

        // the two halves of what follows '[delay]'. The line keeps its own trailing spaces
        private static @Nullable Delayed delayed(String args) {
            String written = args.stripLeading();
            int space = written.indexOf(' ');

            return space < 0
                    ? null
                    : new Delayed(written.substring(0, space), written.substring(space + 1).stripLeading());
        }
    }
}