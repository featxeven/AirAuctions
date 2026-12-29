package com.ftxeven.airauctions.api.event;

import com.ftxeven.airauctions.model.Listing;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

// after an auction, or part of one, is bought, or a bid is won. Async when it was settled off the server's threads
public final class ListingSoldEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Listing listing;
    private final UUID buyer;
    private final int amount;
    private final double price;
    private final double tax;

    public ListingSoldEvent(Listing listing,
                            UUID buyer,
                            int amount,
                            double price,
                            double tax) {
        super(!Bukkit.isPrimaryThread());
        this.listing = listing;
        this.buyer = buyer;
        this.amount = amount;
        this.price = price;
        this.tax = tax;
    }

    // as it was just before the sale
    public Listing listing() {
        return listing;
    }

    public UUID buyer() {
        return buyer;
    }

    public int amount() {
        return amount;
    }

    public double price() {
        return price;
    }

    // taken out of the price before the seller gets it
    public double tax() {
        return tax;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}