package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.ScreenView;
import com.ftxeven.airauctions.core.gui.render.DynamicRenderer;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

// The DIALOG renderer. Every showing of a session's dialog gets a generation, which its buttons carry back as
// '<namespace>:dialog/<generation>/<button>', so clicks from a replaced dialog can be ignored
public final class DialogView implements ScreenView {

    private static final String CLICK_PREFIX = "dialog/";
    private static final String EXIT = "exit";

    private final GuiManager manager;
    private final DialogResolver resolver;
    private final DialogBuilder builder;
    private final String namespace;
    private final AtomicLong generations = new AtomicLong();

    public DialogView(GuiManager manager,
                      DialogResolver resolver,
                      DialogBuilder builder,
                      String namespace) {
        this.manager = manager;
        this.resolver = resolver;
        this.builder = builder;
        this.namespace = namespace;
    }

    // Lifecycle

    @Override
    public boolean open(Player viewer,
                        GuiSession session,
                        @Nullable GuiSession previous,
                        boolean entry) {
        // The client leaves a container for a dialog without the server hearing of it
        if (previous != null && viewer.getOpenInventory().getTopInventory().equals(previous.inventory())) {
            viewer.closeInventory();
        }

        manager.remember(viewer, session);
        return show(viewer, session, Map.of(), Map.of());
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
        DialogSource source = source(viewer, session);

        if (source == null) {
            return false;
        }

        long generation = generations.incrementAndGet();
        ResolvedDialog shown = show(viewer, source, carried, errors, keyed(generation));

        if (shown == null) {
            return false;
        }

        session.dialog().show(shown, generation);
        return true;
    }

    // Shows a dialog that belongs to no session (a prompt). Null when it can't be shown
    public @Nullable ResolvedDialog show(Player viewer,
                                         DialogSource source,
                                         Map<String, String> carried,
                                         Map<String, String> errors,
                                         DialogBuilder.ClickRoute route) {
        ResolvedDialog resolved = resolver.resolve(viewer, source, carried, errors);
        Dialog dialog = builder.build(viewer, source, resolved, route);

        if (dialog == null) {
            return null;
        }

        viewer.showDialog(dialog);
        return resolved;
    }

    // The session's dialog, with what its screen draws behind the body.
    private @Nullable DialogSource source(Player viewer,
                                          GuiSession session) {
        DynamicRenderer screen = manager.dynamicRenderer(session.definition().id());

        return DialogSource.of(session, screen != null
                ? name -> screen.entry(viewer, session, name)
                : name -> null);
    }

    // Click keys

    private DialogBuilder.ClickRoute keyed(long generation) {
        return (dialog, button) -> button.reported()
                ? DialogAction.customClick(clickKey(generation, button.index()), null)
                : null;
    }

    private Key clickKey(long generation, int button) {
        return Key.key(namespace, CLICK_PREFIX + generation + "/" + (button < 0 ? EXIT : String.valueOf(button)));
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
            long generation = Long.parseLong(parts[0]);

            if (parts[1].equals(EXIT)) {
                return new ClickId(generation, -1);
            }

            int button = Integer.parseInt(parts[1]);

            return button >= 0 ? new ClickId(generation, button) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // 'button' is the position among the dialog's 'buttons', -1 for 'exit'.
    public record ClickId(long generation,
                          int button) {

        public boolean exit() {
            return button < 0;
        }
    }
}