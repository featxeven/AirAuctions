package com.ftxeven.airauctions.model;

import org.bukkit.inventory.ItemStack;

// a listing that doesn't exist yet: what a seller is about to put up. Price and economy can still change
public final class ListingDraft {

    private final ListingType type;
    private final ItemStack itemSnapshot;
    private final int slot;
    private final int amount;
    private final int bidDurationSeconds; // -1 for an auction

    private double price;
    private String economyId;

    private ListingDraft(ListingType type,
                         ItemStack itemSnapshot,
                         int slot,
                         int amount,
                         int bidDurationSeconds,
                         double price,
                         String economyId) {
        this.type = type;
        this.itemSnapshot = itemSnapshot.clone();
        this.slot = slot;
        this.amount = amount;
        this.bidDurationSeconds = bidDurationSeconds;
        this.price = price;
        this.economyId = economyId;
    }

    public static ListingDraft auction(ItemStack itemSnapshot,
                                       int slot,
                                       int amount,
                                       double price,
                                       String economyId) {
        return new ListingDraft(ListingType.AUCTION, itemSnapshot, slot, amount, -1, price, economyId);
    }

    public static ListingDraft bid(ItemStack itemSnapshot,
                                   int slot,
                                   int amount,
                                   int durationSeconds,
                                   double price,
                                   String economyId) {
        return new ListingDraft(ListingType.BID, itemSnapshot, slot, amount, durationSeconds, price, economyId);
    }

    public ListingDraft copy() {
        return new ListingDraft(type, itemSnapshot, slot, amount, bidDurationSeconds, price, economyId);
    }

    public ListingType type() {
        return type;
    }

    public ItemStack itemSnapshot() {
        return itemSnapshot.clone();
    }

    public int slot() {
        return slot;
    }

    public int amount() {
        return amount;
    }

    public int bidDurationSeconds() {
        return bidDurationSeconds;
    }

    public double price() {
        return price;
    }

    public void price(double price) {
        this.price = price;
    }

    public String economyId() {
        return economyId;
    }

    public void economyId(String economyId) {
        this.economyId = economyId;
    }

    public ItemStack asStack() {
        ItemStack stack = itemSnapshot.clone();
        stack.setAmount(amount);
        return stack;
    }
}