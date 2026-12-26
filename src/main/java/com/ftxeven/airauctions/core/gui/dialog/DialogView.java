package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.ScreenView;
import com.ftxeven.airauctions.core.gui.render.DynamicRenderer;
import com.ftxeven.airauctions.core.util.Scheduler;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

// The DIALOG renderer. Every showing of a session's dialog gets a generation, which its clicks carry back as
// '<namespace>:dialog/<generation>/<id>', so clicks from a replaced dialog can be ignored
public final class DialogView implements ScreenView {

    private static final String CLICK_PREFIX = "dialog/";

    private final GuiManager manager;
    private final DialogResolver resolver;
    private final DialogBuilder builder;
    private final String namespace;
    private final Consumer<String> warn;
    private final AtomicLong generations = new AtomicLong();

    public DialogView(GuiManager manager,
                      DialogResolver resolver,
                      DialogBuilder builder,
                      String namespace,
                      Consumer<String> warn) {
        this.manager = manager;
        this.resolver = resolver;
        this.builder = builder;
        this.namespace = namespace;
        this.warn = warn;
    }

    // Lifecycle

    @Override
    public boolean open(Player viewer,
                        GuiSession session,
                        @Nullable GuiSession previous,
                        boolean entry) {
        // The client leaves a container for a dialog without the server hearing of it
        if (previous != null && previous.owns(viewer.getOpenInventory().getTopInventory())) {
            viewer.closeInventory();
        }

        manager.remember(viewer, session);

        if (!show(viewer, session, Map.of(), Map.of())) {
            return false;
        }

        autoRefresh(viewer, session);
        return true;
    }

    @Override
    public void redraw(Player viewer,
                       GuiSession session,
                       boolean resumed) {
        // Typed text survives only when a click asked for the dialog again or a prompt took the viewer away
        boolean keepTyped = resumed || session.dialog().answering();

        manager.prepare(viewer, session);
        manager.remember(viewer, session);
        show(viewer, session, keepTyped ? session.dialog().values() : Map.of(), Map.of());
    }

    @Override
    public void dismiss(Player viewer, GuiSession session) {
        if (session.dialog().visible()) {
            viewer.closeDialog();
            session.dialog().hide();
        }
    }

    // A dialog has nothing live: [refresh], a failed validation or after-action show it again
    @Override
    public boolean redrawsAfterActions() {
        return false;
    }

    // Showing

    // Null when the session's GUI has no dialog
    public @Nullable ResolvedDialog resolve(Player viewer,
                                            GuiSession session,
                                            Map<String, String> carried,
                                            Map<String, String> errors) {
        DialogSource source = source(viewer, session);

        return source != null ? resolver.resolve(viewer, source, carried, errors) : null;
    }

    public boolean show(Player viewer,
                        GuiSession session,
                        Map<String, String> carried,
                        Map<String, String> errors) {
        return send(viewer, session, carried, errors, generations.incrementAndGet());
    }

    // Shows a dialog that belongs to no session (a prompt). Null when it can't be shown
    public @Nullable ResolvedDialog show(Player viewer,
                                         DialogSource source,
                                         Map<String, String> carried,
                                         Map<String, String> errors,
                                         DialogBuilder.ClickRoute route) {
        ResolvedDialog resolved = resolver.resolve(viewer, source, carried, errors);
        Dialog dialog = builder.build(viewer, resolved, route);

        if (dialog == null) {
            return null;
        }

        viewer.showDialog(dialog);
        return resolved;
    }

    private boolean send(Player viewer,
                         GuiSession session,
                         Map<String, String> carried,
                         Map<String, String> errors,
                         long generation) {
        DialogSource source = source(viewer, session);
        ResolvedDialog shown = source != null ? show(viewer, source, carried, errors, keyed(generation)) : null;

        if (shown == null) {
            return false;
        }

        session.dialog().show(shown, generation);
        return true;
    }

    // Timers

    private void autoRefresh(Player viewer,
                             GuiSession session) {
        int interval = session.definition().settings().dialog().refreshInterval();

        if (interval < 1 || !session.active()) {
            return;
        }

        session.refreshTask(Scheduler.runEntityTimer(
                viewer, () -> resend(viewer, session), interval, interval));
    }

    // keeps the generation, so that a click already on its way still counts
    private void resend(Player viewer,
                        GuiSession session) {
        DialogState state = session.dialog();
        long generation = state.generation();
        ResolvedDialog shown = state.showing(generation);

        if (shown == null || !session.active() || session.awaitingPrompt() || state.answering() || viewer.isDead()) {
            return;
        }

        InventoryType window = viewer.getOpenInventory().getType();

        // a window opened over the dialog took its place, and closing that window mustn't bring it back
        if (window != InventoryType.CRAFTING && window != InventoryType.CREATIVE) {
            state.hide();
            return;
        }

        if (!shown.resendable()) {
            warn.accept("GUI '" + shown.guiId() + "' sets dialog.refresh-interval, which needs after-action: NONE, "
                    + "no inputs, no 'url' or 'suggest' button, and 'can-close: false' or an 'exit' button");
            return;
        }

        manager.prepare(viewer, session);
        send(viewer, session, state.values(), Map.of(), generation);
    }

    // The session's dialog, with the lists its screen holds
    private @Nullable DialogSource source(Player viewer,
                                          GuiSession session) {
        DynamicRenderer screen = manager.dynamicRenderer(session.definition().id());

        return DialogSource.of(session, screen != null
                ? name -> screen.entries(viewer, session, name)
                : name -> null);
    }

    // Click keys

    private DialogBuilder.ClickRoute keyed(long generation) {
        return new DialogBuilder.ClickRoute() {
            @Override
            public @Nullable DialogAction route(ResolvedDialog dialog,
                                                ResolvedDialog.Button button) {
                return button.reported()
                        ? DialogAction.customClick(clickKey(generation, button.id()), null)
                        : null;
            }

            @Override
            public Component clickable(Component drawn,
                                       ResolvedDialog.Layer layer) {
                return layer.actions().isEmpty()
                        ? drawn
                        : drawn.clickEvent(ClickEvent.custom(
                        clickKey(generation, layer.id()), BinaryTagHolder.binaryTagHolder("{}")));
            }
        };
    }

    private Key clickKey(long generation, String id) {
        return Key.key(namespace, CLICK_PREFIX + generation + "/" + id);
    }

    // null for a key that isn't one of this view's.
    public @Nullable ClickId parse(Key key) {
        if (!key.namespace().equals(namespace) || !key.value().startsWith(CLICK_PREFIX)) {
            return null;
        }

        String[] parts = key.value().substring(CLICK_PREFIX.length()).split("/");

        if (parts.length != 2) {
            return null;
        }

        try {
            return new ClickId(Long.parseLong(parts[0]), parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // 'id' is that of a footer button or a canvas layer
    public record ClickId(long generation,
                          String id) {

        public boolean exit() {
            return id.equals(ResolvedDialog.Button.EXIT);
        }
    }
}