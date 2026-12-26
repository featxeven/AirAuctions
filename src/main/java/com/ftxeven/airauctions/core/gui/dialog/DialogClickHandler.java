package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import com.ftxeven.airauctions.core.util.Scheduler;
import io.papermc.paper.dialog.DialogResponseView;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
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
                                    DialogView.ClickId id,
                                    @Nullable DialogResponseView response) {
        ResolvedDialog.Click clicked = shown.click(id.id());

        if (clicked == null) {
            return null;
        }

        // a canvas is clicked as text, which brings nothing of what the inputs hold: the last known values stand
        Map<String, String> values = clicked instanceof ResolvedDialog.Layer
                ? session.dialog().values()
                : shown.read(response);

        if (values == null) {
            return null;
        }

        // From here on a [refresh] keeps what was typed
        session.dialog().values(values);

        // settled against what was just submitted: a priority tier can stop showing what was clicked
        manager.prepare(viewer, session);

        ResolvedDialog current = dialogs.resolve(viewer, session, values, Map.of());
        ResolvedDialog.Click click = current != null ? current.click(id.id()) : null;

        // the screen's entry it stood for can have left, or another one taken its place
        boolean stale = RenderEntry.replaced(clicked.entryId(), click != null ? click.entryId() : null);

        if (click == null || stale) {
            dialogs.show(viewer, session, values, Map.of());

            if (stale) {
                manager.staleClick(viewer, session);
            }

            return null;
        }

        // The rules are the ones the player saw: they were settled when the dialog was shown.
        if (click.validate()) {
            Map<String, String> errors = shown.errors(values);

            if (!errors.isEmpty()) {
                dialogs.show(viewer, session, values, errors);
                return null;
            }
        }

        if (manager.coolingDown(viewer, session, cooldownKey(shown, click), click.cooldown(), click.cooldownMessage())) {
            if (shown.afterAction() != GuiSettings.Dialog.AfterAction.NONE) {
                dialogs.show(viewer, session, values, Map.of());
            }

            return null;
        }

        return new Answer(shown, current, click, id.exit(), id.generation());
    }

    private void run(Player viewer,
                     GuiSession session,
                     Answer answer) {
        ResolvedDialog current = answer.current();
        ResolvedDialog.Click click = answer.click();

        Map<String, String> placeholders = new LinkedHashMap<>(current.placeholders());
        Map<String, String> display = new LinkedHashMap<>(current.display());

        // only actions the dialog writes itself were checked against its inputs, so no others see what was typed
        if (!click.readsInputs()) {
            placeholders.keySet().removeIf(key -> key.startsWith(ResolvedDialog.INPUT_PREFIX));
            display.keySet().removeIf(key -> key.startsWith(ResolvedDialog.INPUT_PREFIX));
        }

        placeholders.putAll(click.vars());
        display.putAll(click.vars());

        String itemKey = "<click:" + click.name() + ">";
        ActionContext context = new ActionContext(viewer, session, manager, placeholders, display, click.flags(current.flagResolver()), itemKey);

        CompletableFuture<Void> done = actions.start(click.actions(), context);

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
                logger.warning("The actions of '" + click.name() + "' in GUI '" + answer.shown().guiId()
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

    // tracked per player, GUI and button or layer
    private static String cooldownKey(ResolvedDialog shown,
                                      ResolvedDialog.Click click) {
        return "dialog:" + shown.guiId() + ":" + click.name();
    }

    // 'shown' is the dialog the player clicked in, 'current' the same dialog settled against what they submitted
    private record Answer(ResolvedDialog shown,
                          ResolvedDialog current,
                          ResolvedDialog.Click click,
                          boolean exit,
                          long generation
    ) {
    }
}