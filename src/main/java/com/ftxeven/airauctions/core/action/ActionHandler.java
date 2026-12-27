package com.ftxeven.airauctions.core.action;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

// what a '[key] args' line does. One that has to be waited for is built with 'awaited', one with more rights than
// whoever sets it off with 'elevated'
@FunctionalInterface
public interface ActionHandler<C> {

    void execute(C context,
                 String args);

    default CompletableFuture<Void> start(C context,
                                          String args) {
        execute(context, args);
        return CompletableFuture.completedFuture(null);
    }

    // whether it runs with rights the sender doesn't have, so what players type has to be checked before reaching it
    default boolean runsElevated() {
        return false;
    }

    static <C> ActionHandler<C> awaited(BiFunction<C, String, CompletableFuture<Void>> async) {
        return new ActionHandler<>() {
            @Override
            public void execute(C context,
                                String args) {
                async.apply(context, args);
            }

            @Override
            public CompletableFuture<Void> start(C context,
                                                 String args) {
                return async.apply(context, args);
            }
        };
    }

    // 'action', marked as running elevated
    static <C> ActionHandler<C> elevated(ActionHandler<C> action) {
        return new ActionHandler<>() {
            @Override
            public void execute(C context,
                                String args) {
                action.execute(context, args);
            }

            @Override
            public CompletableFuture<Void> start(C context,
                                                 String args) {
                return action.start(context, args);
            }

            @Override
            public boolean runsElevated() {
                return true;
            }
        };
    }
}