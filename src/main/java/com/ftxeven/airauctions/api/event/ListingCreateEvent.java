package com.ftxeven.airauctions.api.event;

import com.ftxeven.airauctions.model.Listing;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

// before the fee and the item are taken, every check passed
public final class ListingCreateEvent extends CancellablePlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Listing listing;

    public ListingCreateEvent(Player seller,
                              Listing listing) {
        super(seller);
        this.listing = listing;
    }

    // as it is about to be stored, without an id yet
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