package com.ftxeven.airauctions.gui.action;

import com.ftxeven.airauctions.core.action.ActionHandler;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Notices;

import java.util.Map;

// '[confirm:key]': checks the click may go ahead, then opens the screen that asks the player to confirm it
final class ConfirmGates {

    sealed interface Check {

        static Check ask(String guiId, Map<String, Object> attributes) {
            return new Ask(guiId, attributes);
        }

        static Check deny(Denial denial) {
            return new Deny(denial);
        }

        record Ask(String guiId, Map<String, Object> attributes) implements Check {
        }

        record Deny(Denial denial) implements Check {
        }
    }

    @FunctionalInterface
    interface Gate {
        Check check(ActionContext context, String args);
    }

    private final Notices notices;

    ConfirmGates(Notices notices) {
        this.notices = notices;
    }

    void register(Actions actions,
                  String key,
                  ActionHandler<? super ActionContext> action,
                  Gate gate) {
        actions.registerConfirmable(key, action, (context, args) -> {
            switch (gate.check(context, args)) {
                case Check.Ask(var guiId, var attributes) -> ListingActions.open(context, guiId, "", attributes);
                case Check.Deny(var denial) -> notices.send(context.viewer(), denial, context.display());
            }
        });
    }
}