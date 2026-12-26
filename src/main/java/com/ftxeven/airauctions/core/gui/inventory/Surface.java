package com.ftxeven.airauctions.core.gui.inventory;

import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

// everything a session draws on: the window and, when the GUI hides it, the area of the viewer's own inventory
public final class Surface implements InventoryHolder {

    private final ItemStack @Nullable [] playerArea; // null while the viewer sees their own inventory
    private ItemStack @Nullable [] sent;
    private Inventory window;

    public Surface(GuiSettings.Inventory settings) {
        this.window = Bukkit.createInventory(this, settings.rows() * 9);
        this.playerArea = settings.hidePlayerInventory()
                ? new ItemStack[GuiSettings.Inventory.PLAYER_SLOTS]
                : null;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return window;
    }

    public boolean hidesPlayerInventory() {
        return playerArea != null;
    }

    // whether 'settings' describe a window of this shape
    public boolean fits(GuiSettings.Inventory settings) {
        return window.getSize() == settings.rows() * 9
                && hidesPlayerInventory() == settings.hidePlayerInventory();
    }

    // Drawing

    public boolean contains(int slot) {
        return slot >= 0 && slot < window.getSize() + (playerArea != null ? playerArea.length : 0);
    }

    // slots outside the surface are ignored
    public void set(int slot, @Nullable ItemStack item) {
        if (!contains(slot)) {
            return;
        }

        if (slot < window.getSize()) {
            window.setItem(slot, item);
        } else if (playerArea != null) {
            playerArea[slot - window.getSize()] = item;
        }
    }

    public void clear() {
        window.clear();

        if (playerArea != null) {
            Arrays.fill(playerArea, null);
        }
    }

    // a title is fixed once a window exists, so the drawn items move to a new one
    public void title(Component title) {
        Inventory titled = Bukkit.createInventory(this, window.getSize(), title);

        titled.setContents(window.getContents());
        window = titled;
    }

    // Player area

    // what to send in place of the viewer's inventory, null when they keep seeing their own
    public ItemStack @Nullable [] snapshot() {
        sent = playerArea != null ? playerArea.clone() : null;
        return sent;
    }

    // whether the player area changed since the last snapshot
    public boolean stale() {
        return playerArea != null && !Arrays.equals(playerArea, sent);
    }
}