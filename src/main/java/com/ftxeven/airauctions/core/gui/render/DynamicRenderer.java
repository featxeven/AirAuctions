package com.ftxeven.airauctions.core.gui.render;

import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

// what a plugin GUI adds on top of what its file configures
@FunctionalInterface
public interface DynamicRenderer {

    // draws into the session's inventory. Only runs for a GUI shown as an inventory
    void render(Player viewer,
                GuiSession session);

    // works out what the screen holds (total pages, placeholders). Runs whichever renderer shows the GUI.
    default void prepare(Player viewer,
                         GuiSession session) {
    }

    // What a dialog body ITEM with 'source: <name>' shows, drawn the way 'render' draws it. Null when the screen
    // has nothing by that name
    default @Nullable RenderEntry entry(Player viewer,
                                        GuiSession session,
                                        String source) {
        return null;
    }

    // whether a 'force-reopen' GUI keeps its window and only has it renamed
    default boolean updatesTitleInPlace() {
        return false;
    }
}