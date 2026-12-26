package com.ftxeven.airauctions.core.gui.inventory;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenWindow;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPlayerInventory;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

// rewrites every packet that would show the client its inventory, and renames open windows
final class PacketInventoryMask extends PacketListenerAbstract implements PlayerInventoryMask {

    private static final int STORAGE = 36;
    private static final int PLAYER_WINDOW = 0;
    private static final int PLAYER_WINDOW_OFFSET = 9;
    private static final int RAW_INVENTORY = -2;

    private record Mask(int offset, List<ItemStack> items) {
    }

    private static final class View {
        private @Nullable Mask pending; // for the window about to open
        private @Nullable Mask active;  // of the window that is open
        private int windowId;
        private int windowType;
        private boolean retitling; // our own rename is going out
    }

    private final Map<UUID, View> views = new ConcurrentHashMap<>();
    private volatile boolean retitleFailed;

    PacketInventoryMask() {
        super(PacketListenerPriority.HIGH);
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    @Override
    public void open(Player viewer,
                     int offset,
                     org.bukkit.inventory.ItemStack @Nullable [] items,
                     Runnable opener) {
        if (items == null) {
            opener.run(); // a window that opens with nothing pending is unmasked
            return;
        }

        Mask mask = new Mask(offset, convert(items));
        views.computeIfAbsent(viewer.getUniqueId(), id -> new View());

        onEventLoop(viewer, view -> view.pending = mask);
        opener.run();
        onEventLoop(viewer, view -> view.pending = null); // the open may have been cancelled
    }

    @Override
    public void update(Player viewer, org.bukkit.inventory.ItemStack[] items) {
        List<ItemStack> converted = convert(items);

        onEventLoop(viewer, view -> {
            if (view.active != null) {
                view.active = new Mask(view.active.offset(), converted);
            }
        });
    }

    @Override
    public void lift(Player viewer) {
        onEventLoop(viewer, view -> view.active = null);
    }

    @Override
    public boolean retitle(Player viewer, Component title) {
        if (retitleFailed || !views.containsKey(viewer.getUniqueId())) {
            return false;
        }

        // on the event loop, behind the packet that opened the window, so the id and type are that window's
        onEventLoop(viewer, view -> {
            view.retitling = true;

            try {
                PacketEvents.getAPI().getPlayerManager().sendPacket(
                        viewer, new WrapperPlayServerOpenWindow(view.windowId, view.windowType, title));
            } catch (RuntimeException | LinkageError e) {
                retitleFailed = true;
                Bukkit.getLogger().warning("Could not update a GUI title, GUIs will be reopened instead: " + e);
            } finally {
                view.retitling = false;
            }
        });

        viewer.updateInventory(); // the client empties the window on a new screen
        return true;
    }

    @Override
    public void shutdown() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
        views.clear();
    }

    // Packets

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (!(event.getPacketType() instanceof PacketType.Play.Server type)) {
            return;
        }

        UUID id = event.getUser().getUUID();

        if (id == null) {
            return;
        }

        if (type == PacketType.Play.Server.OPEN_WINDOW) {
            opened(event, views.computeIfAbsent(id, key -> new View()));
            return;
        }

        View view = views.get(id);

        if (view == null) {
            return;
        }

        switch (type) {
            case WINDOW_ITEMS -> maskWindow(event, view);
            case SET_SLOT -> maskSlot(event, view);
            case SET_PLAYER_INVENTORY -> maskPlayerSlot(event, view);
            default -> {
            }
        }
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        UUID id = event.getUser().getUUID();

        if (id != null) {
            views.remove(id);
        }
    }

    private void opened(PacketSendEvent event, View view) {
        if (view.retitling) {
            return; // the same window under a new name, so its mask stays
        }

        WrapperPlayServerOpenWindow packet = new WrapperPlayServerOpenWindow(event);

        view.windowId = packet.getContainerId();
        view.windowType = packet.getType();
        view.active = view.pending;
        view.pending = null;
    }

    private void maskWindow(PacketSendEvent event, View view) {
        Mask mask = view.active;

        if (mask == null) {
            return;
        }

        WrapperPlayServerWindowItems packet = new WrapperPlayServerWindowItems(event);
        int windowId = packet.getWindowId();

        if (windowId != view.windowId && windowId != PLAYER_WINDOW) {
            return;
        }

        int offset = windowId == PLAYER_WINDOW ? PLAYER_WINDOW_OFFSET : mask.offset();
        List<ItemStack> items = new ArrayList<>(packet.getItems());

        for (int i = 0; i < STORAGE && offset + i < items.size(); i++) {
            items.set(offset + i, mask.items().get(i));
        }

        packet.setItems(items);
        event.markForReEncode(true);
    }

    private void maskSlot(PacketSendEvent event, View view) {
        Mask mask = view.active;

        if (mask == null) {
            return;
        }

        WrapperPlayServerSetSlot packet = new WrapperPlayServerSetSlot(event);
        int windowId = packet.getWindowId();
        int index;

        if (windowId == view.windowId) {
            index = packet.getSlot() - mask.offset();
        } else if (windowId == PLAYER_WINDOW) {
            index = packet.getSlot() - PLAYER_WINDOW_OFFSET;
        } else if (windowId == RAW_INVENTORY) {
            index = storageIndex(packet.getSlot());
        } else {
            return;
        }

        if (index >= 0 && index < STORAGE) {
            packet.setItem(mask.items().get(index));
            event.markForReEncode(true);
        }
    }

    private void maskPlayerSlot(PacketSendEvent event, View view) {
        Mask mask = view.active;

        if (mask == null) {
            return;
        }

        WrapperPlayServerSetPlayerInventory packet = new WrapperPlayServerSetPlayerInventory(event);
        int index = storageIndex(packet.getSlot());

        if (index >= 0) {
            packet.setStack(mask.items().get(index));
            event.markForReEncode(true);
        }
    }

    // Helpers

    private void onEventLoop(Player viewer, Consumer<View> change) {
        View view = views.get(viewer.getUniqueId());
        Object channel = PacketEvents.getAPI().getPlayerManager().getChannel(viewer);

        if (view != null && channel != null) {
            ChannelHelper.runInEventLoop(channel, () -> change.accept(view));
        }
    }

    // the inventory counts the hotbar first, windows count it last. -1 for armor and offhand
    private static int storageIndex(int slot) {
        return slot >= 0 && slot < STORAGE ? (slot + 27) % STORAGE : -1;
    }

    private static List<ItemStack> convert(org.bukkit.inventory.ItemStack[] items) {
        return Arrays.stream(items)
                .map(item -> item != null ? SpigotConversionUtil.fromBukkitItemStack(item) : ItemStack.EMPTY)
                .toList();
    }
}