package com.ftxeven.airauctions.api.event;

import com.ftxeven.airauctions.model.Listing;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

// after a listing ran out of time: an auction with stock left, or a bid nobody offered on
public final class ListingExpireEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Listing listing;

    public ListingExpireEvent(Listing listing) {
        super(!Bukkit.isPrimaryThread());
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