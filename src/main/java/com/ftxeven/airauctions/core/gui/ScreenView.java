package com.ftxeven.airauctions.core.gui;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

// One way of putting a session on a player's screen
public interface ScreenView {

    // 'previous' is the session this one replaces, 'entry' whether a new history starts.
    // False when nothing could be shown
    boolean open(Player viewer,
                 GuiSession session,
                 @Nullable GuiSession previous,
                 boolean entry);

    // shows the session as it is now. 'resumed' when a prompt had taken the screen away
    void redraw(Player viewer,
                GuiSession session,
                boolean resumed);

    // Takes the screen away. The session may live on
    void dismiss(Player viewer,
                 GuiSession session);

    // The session is over, or a new entry replaced it
    default void closed(Player viewer,
                        GuiSession session) {
    }

    default boolean redrawsAfterActions() {
        return true;
    }
}