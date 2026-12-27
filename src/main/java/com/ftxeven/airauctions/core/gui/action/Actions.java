package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.action.ActionEngine;
import com.ftxeven.airauctions.core.action.ActionHandler;
import com.ftxeven.airauctions.core.action.ActionList;
import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

// every '[key]' a GUI has. Running them is core/action's job, this adds confirmation gates, redraws and what the
// loader has to know about an action before anything runs
public final class Actions {

    public enum Trait {
        ELEVATED, // the action says so itself
        LEAVES // takes the viewer off the screen
    }

    private static final String CONFIRM_PREFIX = "confirm:";

    private final ActionEngine<ActionContext> engine;
    private final Set<String> leaving = new HashSet<>();

    public Actions(ConditionEvaluator conditions,
                   Logger logger) {
        this.engine = new ActionEngine<>(conditions, logger);
    }

    // Registration

    public Actions register(String key,
                            ActionHandler<? super ActionContext> action) {
        engine.register(key, action);
        return this;
    }

    // '[key]' runs 'action', '[confirm:key]' runs 'gate' (what asks for confirmation first)
    public Actions registerConfirmable(String key,
                                       ActionHandler<? super ActionContext> action,
                                       ActionHandler<? super ActionContext> gate) {
        return register(key, action).register(CONFIRM_PREFIX + key, gate);
    }

    public Actions markLeaving(String... keys) {
        for (String key : keys) {
            leaving.add(key.toLowerCase(Locale.ROOT));
        }

        return this;
    }

    // 'confirm:<key>' ends up running '<key>', so it has its traits
    public boolean has(String key,
                       Trait trait) {
        String name = key.toLowerCase(Locale.ROOT);

        if (name.startsWith(CONFIRM_PREFIX)) {
            name = name.substring(CONFIRM_PREFIX.length());
        }

        return switch (trait) {
            case ELEVATED -> {
                ActionHandler<? super ActionContext> action = engine.resolve(name);
                yield action != null && action.runsElevated();
            }
            case LEAVES -> leaving.contains(name);
        };
    }

    public @Nullable ActionHandler<? super ActionContext> resolve(String key) {
        return engine.resolve(key);
    }

    // Running

    // runs 'lines', and redraws the screen once anything that had to be waited for is done
    public void run(List<String> lines,
                    ActionContext context) {
        CompletableFuture<Void> done = start(lines, context);

        if (!done.isDone()) {
            done.thenRun(context::onSettled);
        }
    }

    // runs 'lines' and leaves what is shown afterwards to the caller
    public CompletableFuture<Void> start(List<String> lines,
                                         ActionContext context) {
        return engine.run(ActionList.of(lines), context);
    }
}