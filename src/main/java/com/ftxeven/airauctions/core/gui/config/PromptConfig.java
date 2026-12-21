package com.ftxeven.airauctions.core.gui.config;

import com.ftxeven.airauctions.core.gui.prompt.CancelBehavior;

import java.util.List;
import java.util.Map;

// A prompt of one input method: what the player is shown, and what happens when they back out of it
public sealed interface PromptConfig {

    CancelBehavior onCancel();

    record Chat(CancelBehavior onCancel,
                String cancelKey,
                List<String> lines
    ) implements PromptConfig {

        public Chat {
            lines = List.copyOf(lines);
        }
    }

    record Sign(Map<Integer, String> lines) implements PromptConfig {

        public Sign {
            lines = Map.copyOf(lines);
        }

        // the client can't tell Esc from Done on an empty line, so backing out of a sign always goes back
        @Override
        public CancelBehavior onCancel() {
            return CancelBehavior.BACK;
        }
    }

    record Dialog(CancelBehavior onCancel,
                  DialogConfig config,
                  GuiSettings.Dialog settings
    ) implements PromptConfig {

        // The key of the text input ('%input_value%'), and the names of the two buttons: submit is the dialog's
        // "yes", cancel its "no"
        public static final String VALUE = "value";
        public static final String SUBMIT = "submit";
        public static final String CANCEL = "cancel";
    }
}