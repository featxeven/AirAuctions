package com.ftxeven.airauctions.core.gui.inventory;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.core.gui.config.ItemConfig;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.gui.render.Lines;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

// what happens when a player clicks inside a GUI shown as an inventory
public final class InventoryClickHandler {

    private final GuiManager manager;
    private final InventoryView inventories;
    private final Items items;
    private final Actions actions;

    private BiConsumer<Player, GuiSession> staleClickHandler = (viewer, session) -> {
    };

    public InventoryClickHandler(GuiManager manager,
                                 InventoryView inventories,
                                 Items items,
                                 Actions actions) {
        this.manager = manager;
        this.inventories = inventories;
        this.items = items;
        this.actions = actions;
    }

    // Fires when a click resolves to a dynamic entry that's already gone by the time the pre-click resync finishes
    public void onStaleClick(BiConsumer<Player, GuiSession> handler) {
        this.staleClickHandler = handler;
    }

    public void handle(InventoryClickEvent event,
                       Player viewer) {
        GuiSession session = manager.session(viewer);

        if (session == null || !session.owns(event.getInventory())) {
            return;
        }

        event.setCancelled(true);

        if (session.canvas().hidesPlayerInventory()) {
            inventories.resync(viewer);
        }

        // raw slots run on into the player's inventory, which is part of the canvas only while hidden
        int slot = event.getRawSlot();

        if (!session.canvas().contains(slot)) {
            return;
        }

        ItemConfig.ClickType type = ItemConfig.ClickType.from(event);

        if (type == null) {
            return; // No action-list key for these
        }

        if (!session.passesGlobalFloor(System.currentTimeMillis())) {
            return; // Anti-spam floor
        }

        GuiSession.DynamicSlot beforeResync = session.dynamicSlot(slot);
        boolean dynamicEntry = beforeResync != null;

        if (!hasLiveAction(viewer, session, slot, type)) {
            return; // Nothing would run for this click.
        }

        // An action is actually about to run off this click's flag checks
        if (dynamicEntry) {
            inventories.render(viewer, session);
        } else {
            manager.prepare(viewer, session);
        }

        GuiSession.DynamicSlot dynamic = session.dynamicSlot(slot);

        if (dynamicEntry && (dynamic == null || identityChanged(beforeResync, dynamic))) {
            notifyStaleClick(viewer, session);
            return;
        }

        ItemConfig item = dynamic == null ? session.itemAt(slot) : null;

        if (dynamic == null && item == null) {
            return; // either a dynamic entry nor a configured static item resolved here
        }

        Items.Resolved resolved = resolve(viewer, session, dynamic, item);

        if (resolved == null) {
            return;
        }

        String key = dynamic != null ? dynamic.key() : item.key();

        if (manager.coolingDown(viewer, session, key, resolved.cooldown(), resolved.cooldownMessage())) {
            return;
        }

        List<String> clickActions = resolved.actions().get(type);

        if (clickActions != null && !clickActions.isEmpty()) {
            Map<String, String> placeholders = dynamic != null
                    ? dynamic.placeholders()
                    : session.placeholders();

            actions.run(
                    clickActions,
                    manager.context(viewer, session, key, placeholders, resolved.flagResolver())
            );

            manager.redrawIfCurrent(viewer, session);
        }
    }

    // Peeks at the currently-known (not yet resynced) state to check whether this click would run anything at all
    private boolean hasLiveAction(Player viewer,
                                  GuiSession session,
                                  int slot,
                                  ItemConfig.ClickType type) {
        GuiSession.DynamicSlot dynamic = session.dynamicSlot(slot);
        ItemConfig item = dynamic == null ? session.itemAt(slot) : null;

        if (dynamic == null && item == null) {
            return false;
        }

        Items.Resolved resolved = resolve(viewer, session, dynamic, item);

        if (resolved == null) {
            return false;
        }

        List<String> clickActions = resolved.actions().get(type);

        return clickActions != null && Lines.anyApplicable(clickActions, resolved.flagResolver());
    }

    // A dynamic entry carries its own resolved fields, a configured item is resolved against the session
    private @Nullable Items.Resolved resolve(Player viewer,
                                             GuiSession session,
                                             GuiSession.@Nullable DynamicSlot dynamic,
                                             @Nullable ItemConfig item) {
        if (dynamic != null) {
            return dynamic.resolved();
        }

        return items.resolve(
                item.template(),
                viewer,
                session.placeholders(),
                session.flagResolver(),
                session.openTick(),
                null
        );
    }

    // A dynamic slot is keyed by position
    private static boolean identityChanged(GuiSession.DynamicSlot before,
                                           @Nullable GuiSession.DynamicSlot after) {
        String identity = before.entryId();

        if (identity == null) {
            return false;
        }

        return after == null || !identity.equals(after.entryId());
    }

    // a stale click's resync can silently correct session.page()/placeholders
    private void notifyStaleClick(Player viewer, GuiSession session) {
        if (session.definition().settings().inventory().forceReopen()) {
            manager.open(
                    viewer,
                    session.baseDefinition(),
                    session.placeholders(),
                    OpenOptions.silentReopen(session.flagResolver())
            );

            GuiSession reopened = manager.session(viewer);

            if (reopened == null) {
                return;
            }

            session = reopened;
        }

        staleClickHandler.accept(viewer, session);
    }
}