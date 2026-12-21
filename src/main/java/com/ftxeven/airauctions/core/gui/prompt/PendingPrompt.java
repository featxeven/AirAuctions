package com.ftxeven.airauctions.core.gui.prompt;

import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.config.PromptConfig;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

// a question still waiting for its answer
record PendingPrompt(ActionContext context,
                     String name,
                     PromptConfig prompt,
                     Consumer<String> onSubmit,
                     @Nullable Location signAt
) {
    Player viewer() {
        return context.viewer();
    }

    void submit(String answer) {
        onSubmit.accept(answer);
    }

    void cancel() {
        switch (prompt.onCancel()) {
            case BACK -> context.manager().resume(viewer());
            case CLOSE -> context.manager().close(viewer());
        }
    }
}