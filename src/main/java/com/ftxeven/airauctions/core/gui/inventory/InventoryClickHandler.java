package com.ftxeven.airauctions.core.gui.inventory;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.core.gui.config.ItemConfig;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.gui.render.Lines;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

// what happens when a player clicks or drags inside a GUI shown as an inventory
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

        LiveContainer live = liveContainer(session);

        if (live == null) {
            click(event, viewer, session);
            return;
        }

        session.settle();
        liveClick(event, viewer, session, live);
        scheduleReconcile(viewer, session, live);
    }

    public void drag(InventoryDragEvent event,
                     Player viewer) {
        GuiSession session = manager.session(viewer);

        if (session == null || !session.owns(event.getInventory())) {
            return;
        }

        LiveContainer live = liveContainer(session);

        if (live == null) {
            event.setCancelled(true);
            return;
        }

        int size = session.canvas().getInventory().getSize();

        if (event.getRawSlots().stream().noneMatch(slot -> slot < size)) {
            return;
        }

        if (!live.canModify()) {
            event.setCancelled(true);
            return;
        }

        ItemStack incoming = event.getOldCursor();
        Map<Integer, ItemStack> allowed = new HashMap<>();
        boolean rejected = false;
        int handedOut = 0;

        for (Map.Entry<Integer, ItemStack> entry : event.getNewItems().entrySet()) {
            int slot = entry.getKey();

            if (slot < size && !(live.isBound(slot) && live.accepts(slot, incoming))) {
                rejected = true;
                continue;
            }

            ItemStack current = event.getView().getItem(slot);
            handedOut += entry.getValue().getAmount() - (isEmpty(current) ? 0 : current.getAmount());
            allowed.put(slot, entry.getValue());
        }

        if (rejected) {
            event.setCancelled(true);
            allowed.forEach((slot, item) -> event.getView().setItem(slot, item));
            returnToCursor(viewer, incoming, incoming.getAmount() - handedOut);
        }

        scheduleReconcile(viewer, session, live);
    }

    // a GUI that hides the player's inventory has nothing to trade items with
    private static @Nullable LiveContainer liveContainer(GuiSession session) {
        return session.canvas().hidesPlayerInventory() ? null : session.liveContainer();
    }

    // Configured items and dynamic entries

    private void click(InventoryClickEvent event,
                       Player viewer,
                       GuiSession session) {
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
            return; // neither a dynamic entry nor a configured static item resolved here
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

    // Live containers

    private void liveClick(InventoryClickEvent event,
                           Player viewer,
                           GuiSession session,
                           LiveContainer live) {
        Inventory top = session.canvas().getInventory();

        if (event.getClick() == ClickType.DOUBLE_CLICK && collectsLocked(top, live, event.getCursor())) {
            event.setCancelled(true);
            return;
        }

        int slot = event.getRawSlot();

        if (slot >= 0 && slot < top.getSize()) {
            if (live.isBound(slot)) {
                topClick(event, viewer, session, live, slot);
            } else {
                click(event, viewer, session);
            }
        } else if (event.isShiftClick()) {
            shiftIn(event, session, live);
        }
    }

    // a double click gathers matching stacks from the whole view, icons and read-only slots included
    private static boolean collectsLocked(Inventory top,
                                          LiveContainer live,
                                          ItemStack cursor) {
        for (int slot = 0; slot < top.getSize(); slot++) {
            if ((!live.canModify() || !live.isBound(slot)) && cursor.isSimilar(top.getItem(slot))) {
                return true;
            }
        }

        return false;
    }

    private void topClick(InventoryClickEvent event,
                          Player viewer,
                          GuiSession session,
                          LiveContainer live,
                          int slot) {
        if (!live.canModify()) {
            event.setCancelled(true);
            return;
        }

        ItemStack incoming = switch (event.getClick()) {
            case NUMBER_KEY -> event.getView().getBottomInventory().getItem(event.getHotbarButton());
            case SWAP_OFFHAND -> viewer.getInventory().getItemInOffHand();
            default -> event.getCursor();
        };

        if (!live.accepts(slot, incoming)) {
            event.setCancelled(true);
            return;
        }

        if (event.getClick() == ClickType.DOUBLE_CLICK || live.isBacked(slot)) {
            return;
        }

        event.setCancelled(true);

        if (!isEmpty(incoming)) {
            live.placeDirect(session, slot, incoming);

            switch (event.getClick()) {
                case NUMBER_KEY -> event.getView().getBottomInventory().setItem(event.getHotbarButton(), null);
                case SWAP_OFFHAND -> viewer.getInventory().setItemInOffHand(null);
                default -> event.getView().setCursor(null);
            }
        }
    }

    private void shiftIn(InventoryClickEvent event,
                         GuiSession session,
                         LiveContainer live) {
        if (!live.canModify()) {
            event.setCancelled(true);
            return;
        }

        Inventory bottom = event.getClickedInventory();
        ItemStack source = event.getCurrentItem();

        if (bottom == null || isEmpty(source)) {
            return;
        }

        event.setCancelled(true);

        ItemStack leftover = live.receive(session, source.clone());

        bottom.setItem(event.getSlot(), leftover != null && leftover.getAmount() > 0 ? leftover : null);
    }

    // a cancelled drag hands the whole cursor back, so what did go in is taken off it a tick later
    private static void returnToCursor(Player viewer,
                                       ItemStack incoming,
                                       int remaining) {
        Scheduler.runEntityLater(viewer, () -> {
            ItemStack cursor = viewer.getItemOnCursor();

            if (isEmpty(cursor) || cursor.isSimilar(incoming)) {
                viewer.setItemOnCursor(remaining > 0 ? incoming.asQuantity(remaining) : null);
            }
        }, 1L);
    }

    private static void scheduleReconcile(Player viewer,
                                          GuiSession session,
                                          LiveContainer live) {
        Scheduler.runEntityLater(viewer, () -> {
            if (session.active() && session.liveContainer() == live) {
                live.reconcile(session);
            }
        }, 1L);
    }

    private static boolean isEmpty(@Nullable ItemStack item) {
        return item == null || item.getType().isAir();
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