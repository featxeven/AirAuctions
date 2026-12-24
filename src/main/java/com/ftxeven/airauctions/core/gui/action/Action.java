package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.action.ActionHandler;

import java.util.concurrent.CompletableFuture;

// what a '[key] args' line does in a GUI. Most finish at once and only implement 'execute'. One that has to be waited
// for is built with 'awaited', and the lines after it run once it completes
@FunctionalInterface
public interface Action extends ActionHandler<ActionContext> {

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

    // one of core/action, for a GUI
    static Action of(ActionHandler<? super ActionContext> handler) {
        return awaited(handler::start);
    }
}