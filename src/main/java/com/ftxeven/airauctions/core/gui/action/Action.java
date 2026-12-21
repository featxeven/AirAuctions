package com.ftxeven.airauctions.core.gui.action;

import java.util.concurrent.CompletableFuture;

// what a '[key] args' line does. Most actions finish at once and only implement 'execute'. One that has to be waited
// for is built with 'awaited', and the lines after it run once it completes
@FunctionalInterface
public interface Action {

    void execute(ActionContext context,
                 String args);

    default CompletableFuture<Void> start(ActionContext context,
                                          String args) {
        execute(context, args);
        return CompletableFuture.completedFuture(null);
    }

    @FunctionalInterface
    interface Async {
        CompletableFuture<Void> start(ActionContext context,
                                      String args);
    }

    static Action awaited(Async async) {
        return new Action() {
            @Override
            public void execute(ActionContext context,
                                String args) {
                async.start(context, args);
            }

            @Override
            public CompletableFuture<Void> start(ActionContext context,
                                                 String args) {
                return async.start(context, args);
            }
        };
    }
}