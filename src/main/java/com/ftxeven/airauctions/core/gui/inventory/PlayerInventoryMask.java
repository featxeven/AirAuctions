package com.ftxeven.airauctions.core.gui.inventory;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

// Shows items in place of the viewer's own inventory while a window is open. Only what the client is told changes
public interface PlayerInventoryMask {

    PlayerInventoryMask NONE = new PlayerInventoryMask() {
        @Override
        public void open(Player viewer, int offset, ItemStack @Nullable [] items, Runnable opener) {
            opener.run();
        }

        @Override
        public void update(Player viewer, ItemStack[] items) {
        }

        @Override
        public void lift(Player viewer) {
        }
    };

    // PacketEvents is optional, and masking needs it
    static boolean supported() {
        return Bukkit.getPluginManager().isPluginEnabled("packetevents");
    }

    static PlayerInventoryMask create() {
        return supported() ? new PacketInventoryMask() : NONE;
    }

    // runs 'opener', whose window lists the player's inventory from slot 'offset' on. Null 'items' open it unmasked
    void open(Player viewer, int offset, ItemStack @Nullable [] items, Runnable opener);

    // new items for the masked window that is open
    void update(Player viewer, ItemStack[] items);

    // the masked window closed
    void lift(Player viewer);

    default void shutdown() {
    }
}