package com.ftxeven.airauctions.core.action;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

// what a '[key] args' line does. One that has to be waited for is built with 'awaited'
@FunctionalInterface
public interface ActionHandler<C> {

    void execute(C context,
                 String args);

    default CompletableFuture<Void> start(C context,
                                          String args) {
        execute(context, args);
        return CompletableFuture.completedFuture(null);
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
}