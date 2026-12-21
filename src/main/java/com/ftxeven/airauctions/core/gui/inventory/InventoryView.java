package com.ftxeven.airauctions.core.gui.inventory;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.ScreenView;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.ItemConfig;
import com.ftxeven.airauctions.core.gui.render.DynamicRenderer;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.util.Messenger;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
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

    public InventoryView(GuiManager manager,
                         Items items,
                         Messenger messenger) {
        this.manager = manager;
        this.items = items;
        this.messenger = messenger;
    }

    // Lifecycle

    @Override
    public boolean open(Player viewer,
                        GuiSession session,
                        @Nullable GuiSession previous,
                        boolean entry) {
        GuiSettings.Inventory settings = settings(session);

        session.attachInventory(Bukkit.createInventory(null, settings.rows() * 9));
        draw(viewer, session);

        Inventory window = titled(viewer, session);

        manager.remember(viewer, session);
        viewer.openInventory(window);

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
        if (settings(session).forceReopen()) {
            manager.open(viewer, session.baseDefinition(), session.placeholders(),
                    OpenOptions.silentReopen(session.flagResolver()));
            return;
        }

        render(viewer, session);
        manager.remember(viewer, session);

        if (resumed) {
            viewer.openInventory(session.inventory());
        }
    }

    @Override
    public void dismiss(Player viewer,
                        GuiSession session) {
        if (viewer.getOpenInventory().getTopInventory().equals(session.inventory())) {
            viewer.closeInventory();
        }
    }

    @Override
    public void closed(Player viewer,
                       GuiSession session) {
        run(settings(session).closeActions(), viewer, session, "<close-actions>");
    }

    // Drawing

    public void render(Player viewer,
                       GuiSession session) {
        manager.prepare(viewer, session);
        draw(viewer, session);
    }

    private void draw(Player viewer,
                      GuiSession session) {
        session.inventory().clear();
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
            if (slot >= 0 && slot < session.inventory().getSize() && !session.covered(slot)) {
                session.inventory().setItem(slot, stack);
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

        session.inventory().setItem(slot, items.build(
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

    private Inventory titled(Player viewer,
                             GuiSession session) {
        Inventory contents = session.inventory();
        Inventory window = Bukkit.createInventory(null, contents.getSize(),
                messenger.renderLine(viewer, settings(session).title(), session.placeholders()));

        window.setContents(contents.getContents());
        session.attachInventory(window);

        return window;
    }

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