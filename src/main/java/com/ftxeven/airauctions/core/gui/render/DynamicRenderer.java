package com.ftxeven.airauctions.core.gui.render;

import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import org.bukkit.entity.Player;

import java.util.List;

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

    // what the list 'name' holds on the page shown, in order. A dialog takes these with 'source: <name>', and
    // 'render' draws them into slots. Empty when the screen has no list by that name
    default List<RenderEntry> entries(Player viewer,
                                      GuiSession session,
                                      String name) {
        return List.of();
    }

    // whether a 'force-reopen' GUI keeps its window and only has it renamed
    default boolean updatesTitleInPlace() {
        return false;
    }
}