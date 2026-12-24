package com.ftxeven.airauctions.core.gui.inventory;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.ScreenView;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.ItemConfig;
import com.ftxeven.airauctions.core.gui.render.DynamicRenderer;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.util.Scheduler;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

// The INVENTORY renderer: a session's window, from opening it to taking it away
public final class InventoryView implements ScreenView {

    private final GuiManager manager;
    private final Items items;
    private final Messenger messenger;
    private final PlayerInventoryMask mask;

    public InventoryView(GuiManager manager,
                         Items items,
                         Messenger messenger,
                         PlayerInventoryMask mask) {
        this.manager = manager;
        this.items = items;
        this.messenger = messenger;
        this.mask = mask;
    }

    // Lifecycle

    @Override
    public boolean open(Player viewer,
                        GuiSession session,
                        @Nullable GuiSession previous,
                        boolean entry) {
        GuiSettings.Inventory settings = settings(session);
        Canvas canvas = new Canvas(settings);

        session.canvas(canvas);
        draw(viewer, session);

        Component title = messenger.renderLine(viewer, settings.title(), session.placeholders(), session.openTick());
        canvas.title(title);
        session.title(title);

        manager.remember(viewer, session);
        show(viewer, canvas);

        if (entry) {
            run(settings.openActions(), viewer, session, "<open-actions>");
        }

        autoRefresh(viewer, session);
        return true;
    }

    @Override
    public void redraw(Player viewer,
                       GuiSession session,
                       boolean resumed) {
        GuiSettings.Inventory settings = settings(session);
        boolean fits = session.canvas().fits(settings);

        // a window can't change shape in place, and pages may differ in rows or in hiding the player's inventory
        if (settings.forceReopen() || !fits) {
            if (fits && !resumed && retitle(viewer, session)) {
                manager.remember(viewer, session);
            } else {
                manager.open(viewer, session.baseDefinition(), session.placeholders(),
                        OpenOptions.silentReopen(session.flagResolver()));
            }

            return;
        }

        render(viewer, session);
        manager.remember(viewer, session);

        if (resumed) {
            show(viewer, session.canvas());
        }
    }

    // for a 'force-reopen' screen that keeps its window and only has it renamed. False when it has to be reopened
    private boolean retitle(Player viewer,
                            GuiSession session) {
        DynamicRenderer dynamic = manager.dynamicRenderer(session.definition().id());

        if (dynamic == null || !dynamic.updatesTitleInPlace()
                || !session.owns(viewer.getOpenInventory().getTopInventory())) {
            return false;
        }

        render(viewer, session);

        // rendered after the redraw, so that it has what prepare() wrote
        Component title = messenger.renderLine(
                viewer, settings(session).title(), session.placeholders(), session.openTick());

        if (title.equals(session.title())) {
            return true;
        }

        if (!mask.retitle(viewer, title)) {
            return false;
        }

        session.title(title);
        return true;
    }

    @Override
    public void dismiss(Player viewer,
                        GuiSession session) {
        if (session.owns(viewer.getOpenInventory().getTopInventory())) {
            viewer.closeInventory();
        }
    }

    @Override
    public void closed(Player viewer,
                       GuiSession session) {
        run(settings(session).closeActions(), viewer, session, "<close-actions>");
    }

    // Player inventory

    // a masked window that closes takes its mask with it, and the viewer is sent their own items again
    public void release(Player viewer,
                        Inventory closed) {
        if (closed.getHolder(false) instanceof Canvas canvas && canvas.hidesPlayerInventory()) {
            mask.lift(viewer);
            resync(viewer);
        }
    }

    // the client acts on a click before the server refuses it, which leaves it wrong about items only it was shown
    public void resync(Player viewer) {
        Scheduler.runEntityLater(viewer, () -> {
            viewer.updateInventory();
            viewer.sendEquipmentChange(viewer, EquipmentSlot.OFF_HAND, viewer.getInventory().getItemInOffHand());
        }, 1L);
    }

    // on disable nothing can be scheduled or listened for, so a masked window is taken down on the spot
    public void restore(Player viewer,
                        GuiSession session) {
        if (session.owns(viewer.getOpenInventory().getTopInventory()) && session.canvas().hidesPlayerInventory()) {
            viewer.closeInventory();
            viewer.updateInventory();
        }
    }

    // Drawing

    public void render(Player viewer,
                       GuiSession session) {
        session.settle();
        manager.prepare(viewer, session);
        draw(viewer, session);
        flush(viewer, session.canvas());
    }

    private void show(Player viewer,
                      Canvas canvas) {
        Inventory window = canvas.getInventory();

        mask.open(viewer, window.getSize(), canvas.snapshot(), () -> viewer.openInventory(window));
    }

    // the window syncs on its own, what stands in for the player's inventory has to be sent
    private void flush(Player viewer,
                       Canvas canvas) {
        if (canvas.stale()) {
            mask.update(viewer, canvas.snapshot());
            viewer.updateInventory();
        }
    }

    private void draw(Player viewer,
                      GuiSession session) {
        session.canvas().clear();
        session.clearDynamicSlots();
        session.clearClaims();

        List<ItemConfig> animated = new ArrayList<>();
        int minInterval = Integer.MAX_VALUE;

        for (ItemConfig item : session.definition().items().values()) {
            Items.Resolved resolved = drawStatic(viewer, session, item);

            if (resolved != null && resolved.animated()) {
                animated.add(item);
                minInterval = Math.min(minInterval, resolved.animationInterval());
            }
        }

        DynamicRenderer dynamic = manager.dynamicRenderer(session.definition().id());

        if (dynamic != null) {
            dynamic.render(viewer, session);
        }

        animate(viewer, session, animated, minInterval);
    }

    private @Nullable Items.Resolved drawStatic(Player viewer,
                                                GuiSession session,
                                                ItemConfig item) {
        Items.Resolved resolved = items.resolve(
                item.template(), viewer, session.placeholders(), session.flagResolver(), session.openTick(), null);

        if (resolved == null) {
            return null;
        }

        ItemStack stack = items.build(
                resolved, viewer, session.placeholders(), settings(session).trimLore(),
                context(session, item.key()), session.openTick(), null);

        for (int slot : item.slots()) {
            if (!session.covered(slot)) {
                session.canvas().set(slot, stack);
            }
        }

        return resolved;
    }

    // Dynamic entries

    public Iterator<Integer> drawEntries(Player viewer,
                                         GuiSession session,
                                         List<RenderEntry> entries,
                                         Iterator<Integer> slots) {
        for (RenderEntry entry : entries) {
            if (!slots.hasNext()) {
                break;
            }

            drawEntry(viewer, session, entry, slots.next());
        }

        return slots;
    }

    public void drawEntries(Player viewer,
                            GuiSession session,
                            List<RenderEntry> entries,
                            Set<Integer> slots) {
        drawEntries(viewer, session, entries, slots.iterator());
    }

    private void drawEntry(Player viewer,
                           GuiSession session,
                           RenderEntry entry,
                           int slot) {
        Items.Resolved resolved = items.resolve(
                entry.template(), viewer, entry.placeholders(), entry.flags(), session.openTick(), entry.baseItem());

        if (resolved == null) {
            return;
        }

        String key = "slot-" + slot;

        session.canvas().set(slot, items.build(
                resolved, viewer, entry.placeholders(), settings(session).trimLore(),
                context(session, key), session.openTick(), entry.baseItem()));

        session.dynamicSlot(slot, key, entry.placeholders(), resolved, entry.entryId(), entry.kind());
    }

    // Timers

    private void animate(Player viewer,
                         GuiSession session,
                         List<ItemConfig> animated,
                         int interval) {
        if (session.animationTask() != null) {
            session.animationTask().cancel();
            session.animationTask(null);
        }

        int refresh = settings(session).refreshInterval();

        // nothing moves, or the auto-refresh already redraws at least as often
        if (animated.isEmpty() || (refresh >= 0 && refresh <= interval)) {
            return;
        }

        session.animationTask(Scheduler.runEntityTimer(viewer, () -> {
            if (session.active() && !session.awaitingPrompt()) {
                animated.forEach(item -> drawStatic(viewer, session, item));
                flush(viewer, session.canvas());
            }
        }, interval, interval).orElse(null));
    }

    private void autoRefresh(Player viewer,
                             GuiSession session) {
        int interval = settings(session).refreshInterval();

        // An open-action may have replaced the screen already: a timer started now would never be cancelled
        if (interval < 0 || !session.active()) {
            return;
        }

        session.refreshTask(Scheduler.runEntityTimer(viewer, () -> {
            if (session.active() && !session.awaitingPrompt()) {
                manager.refresh(viewer);
            }
        }, interval, interval).orElse(null));
    }

    // Helpers

    private void run(List<String> lines,
                     Player viewer,
                     GuiSession session,
                     String key) {
        if (!lines.isEmpty()) {
            manager.actions().run(lines,
                    manager.context(viewer, session, key, session.placeholders(), session.flagResolver()));
        }
    }

    private static GuiSettings.Inventory settings(GuiSession session) {
        return session.definition().settings().inventory();
    }

    private static String context(GuiSession session,
                                  String key) {
        return "GUI '" + session.definition().id() + "', item '" + key + "'";
    }
}