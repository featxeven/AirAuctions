package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.util.Scheduler;
import io.papermc.paper.dialog.DialogResponseView;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

public final class DialogClickHandler {

    private final GuiManager manager;
    private final DialogView dialogs;
    private final Actions actions;
    private final Logger logger;

    public DialogClickHandler(GuiManager manager,
                              DialogView dialogs,
                              Actions actions,
                              Logger logger) {
        this.manager = manager;
        this.dialogs = dialogs;
        this.actions = actions;
        this.logger = logger;
    }

    public void handle(Player viewer,
                       Key key,
                       @Nullable DialogResponseView response) {
        DialogView.ClickId click = dialogs.parse(key);
        GuiSession session = manager.session(viewer);

        if (click == null || session == null) {
            return;
        }

        ResolvedDialog shown = session.dialog().showing(click.generation());

        if (shown == null || !session.dialog().beginAnswer()) {
            return; // from a dialog that has since been replaced, or an earlier click is still being answered
        }

        Answer answer = null;

        try {
            answer = accept(viewer, session, shown, click, response);
        } finally {
            if (answer == null) {
                session.dialog().endAnswer();
            }
        }

        if (answer != null) {
            run(viewer, session, answer);
        }
    }

    private @Nullable Answer accept(Player viewer,
                                    GuiSession session,
                                    ResolvedDialog shown,
                                    DialogView.ClickId click,
                                    @Nullable DialogResponseView response) {
        Map<String, String> values = shown.read(response);

        if (values == null) {
            return null;
        }

        // From here on a [refresh] keeps what was typed
        session.dialog().values(values);

        // settled against what was just submitted: a priority tier can stop showing the button
        manager.prepare(viewer, session);

        ResolvedDialog current = dialogs.resolve(viewer, session, values, Map.of());
        ResolvedDialog.Button button = current != null ? current.button(click.button()) : null;

        if (button == null) {
            dialogs.show(viewer, session, values, Map.of());
            return null;
        }

        // The rules are the ones the player saw: they were settled when the dialog was shown.
        if (button.validate()) {
            Map<String, String> errors = shown.errors(values);

            if (!errors.isEmpty()) {
                dialogs.show(viewer, session, values, errors);
                return null;
            }
        }

        if (manager.coolingDown(viewer, session, cooldownKey(shown, button), button.cooldown(), button.cooldownMessage())) {
            if (shown.afterAction() != GuiSettings.Dialog.AfterAction.NONE) {
                dialogs.show(viewer, session, values, Map.of());
            }

            return null;
        }

        return new Answer(shown, current, button, click.exit(), click.generation());
    }

    private void run(Player viewer,
                     GuiSession session,
                     Answer answer) {
        ResolvedDialog current = answer.current();
        ResolvedDialog.Button button = answer.button();

        ActionContext context = manager.context(
                viewer,
                session,
                "<button:" + button.name() + ">",
                current.placeholders(),
                current.display(),
                current.flagResolver()
        );

        CompletableFuture<Void> done = actions.start(button.actions(), context);

        if (done.isDone()) {
            conclude(viewer, session, answer);
            return;
        }

        AtomicBoolean concluded = new AtomicBoolean();
        Runnable finish = () -> {
            if (concluded.compareAndSet(false, true)) {
                conclude(viewer, session, answer);
            }
        };

        // Completed on the viewer's own thread
        done.whenComplete((ignored, failure) -> finish.run());

        int timeout = session.definition().settings().dialog().actionTimeout();

        Scheduler.runEntityLater(viewer, () -> {
            if (!concluded.get()) {
                logger.warning("The actions of button '" + button.name() + "' in GUI '" + answer.shown().guiId()
                        + "' took longer than dialog.action-timeout (" + timeout + " ticks), carrying on without them");
                finish.run();
            }
        }, timeout);
    }

    private void conclude(Player viewer,
                          GuiSession session,
                          Answer answer) {
        try {
            if (manager.session(viewer) != session
                    || !session.dialog().shows(answer.generation())
                    || session.awaitingPrompt()) {
                return;
            }

            if (answer.exit()) {
                manager.close(viewer);
                return;
            }

            switch (answer.shown().afterAction()) {
                case NONE -> {
                }
                case CLOSE -> manager.close(viewer);
                case WAIT_FOR_RESPONSE -> manager.refresh(viewer);
            }
        } finally {
            session.dialog().endAnswer();
        }
    }

    // tracked per player, GUI and button
    private static String cooldownKey(ResolvedDialog shown,
                                      ResolvedDialog.Button button) {
        return "dialog:" + shown.guiId() + ":" + button.name();
    }

    // 'shown' is the dialog the player clicked in, 'current' the same dialog settled against what they submitted
    private record Answer(ResolvedDialog shown,
                          ResolvedDialog current,
                          ResolvedDialog.Button button,
                          boolean exit,
                          long generation
    ) {
    }
}