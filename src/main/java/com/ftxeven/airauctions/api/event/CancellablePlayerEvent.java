package com.ftxeven.airauctions.api.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.player.PlayerEvent;

// something a player is about to do, fired on their thread. Cancelling stops it and AirAuctions says nothing,
// so tell the player why
public abstract class CancellablePlayerEvent extends PlayerEvent implements Cancellable {

    private boolean cancelled;

    protected CancellablePlayerEvent(Player player) {
        super(player);
    }

    @Override
    public final boolean isCancelled() {
        return cancelled;
    }

    @Override
    public final void setCancelled(boolean cancelled) {
        this.cancelled = cancelled;
    }
}