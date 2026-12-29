package com.ftxeven.airauctions.api.event;

import com.ftxeven.airauctions.model.Listing;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

// before an offer is paid for and placed
public final class BidPlaceEvent extends CancellablePlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Listing.Bid listing;
    private final double offer;

    public BidPlaceEvent(Player bidder,
                         Listing.Bid listing,
                         double offer) {
        super(bidder);
        this.listing = listing;
        this.offer = offer;
    }

    // as it stands, the current leader included
    public Listing.Bid listing() {
        return listing;
    }

    public double offer() {
        return offer;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}