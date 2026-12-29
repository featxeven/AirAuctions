package com.ftxeven.airauctions.api.event;

import com.ftxeven.airauctions.model.Listing;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

// before a buyer pays for an auction, or part of one
public final class ListingPurchaseEvent extends CancellablePlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Listing.Auction listing;
    private final int amount;
    private final double price;

    public ListingPurchaseEvent(Player buyer,
                                Listing.Auction listing,
                                int amount,
                                double price) {
        super(buyer);
        this.listing = listing;
        this.amount = amount;
        this.price = price;
    }

    public Listing.Auction listing() {
        return listing;
    }

    public int amount() {
        return amount;
    }

    // what the buyer pays for that amount
    public double price() {
        return price;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}