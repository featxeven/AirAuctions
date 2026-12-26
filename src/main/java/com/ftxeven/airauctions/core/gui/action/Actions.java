package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.action.ActionEngine;
import com.ftxeven.airauctions.core.action.ActionHandler;
import com.ftxeven.airauctions.core.action.ActionList;
import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

// every '[key]' a GUI has. Running them is core/action's job, this adds confirmation gates and redraws
public final class Actions {

    private static final String CONFIRM_PREFIX = "confirm:";

    private final ActionEngine<ActionContext> engine;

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