package com.ftxeven.airauctions.api.event;

import com.ftxeven.airauctions.model.Listing;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;

// a listing is up: stored, paid for and the item taken. Fired on the seller's thread
public final class ListingCreatedEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Listing listing;

    public ListingCreatedEvent(Player seller,
                               Listing listing) {
        super(seller);
        this.listing = listing;
    }

    public Listing listing() {
        return listing;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}