package com.ftxeven.airauctions.core.gui.inventory;

import com.ftxeven.airauctions.core.gui.GuiSession;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

// Slots of an inventory GUI holding real items the viewer can put in and take out
public interface LiveContainer {

    boolean isBound(int slot);

    boolean canModify();

    boolean accepts(int slot,
                    @Nullable ItemStack incoming);

    boolean isBacked(int slot);

    // returns what didn't fit
    @Nullable ItemStack receive(GuiSession session,
                                ItemStack incoming);

    void placeDirect(GuiSession session,
                     int slot,
                     ItemStack incoming);

    void reconcile(GuiSession session);

    void close();
}