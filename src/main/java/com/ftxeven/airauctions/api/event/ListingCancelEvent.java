package com.ftxeven.airauctions.api.event;

import com.ftxeven.airauctions.model.Listing;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

// before a seller takes their own listing down
public final class ListingCancelEvent extends CancellablePlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Listing listing;

    public ListingCancelEvent(Player seller,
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