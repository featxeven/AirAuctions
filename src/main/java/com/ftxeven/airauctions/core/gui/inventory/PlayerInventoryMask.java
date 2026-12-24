package com.ftxeven.airauctions.core.gui.inventory;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

// What PacketEvents adds to a window: items shown in place of the viewer's own inventory, and a new title without
// reopening it. Only what the client is told changes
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

    // renames the window the viewer has open. False when nothing was sent
    default boolean retitle(Player viewer, Component title) {
        return false;
    }

    default void shutdown() {
    }
}