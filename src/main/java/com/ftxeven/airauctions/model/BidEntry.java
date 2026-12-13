package com.ftxeven.airauctions.model;

import java.util.Comparator;
import java.util.UUID;

public record BidEntry(
        UUID bidder,
        double offer,
        int totalOffers
) {

    public static final Comparator<BidEntry> HIGHEST_FIRST = Comparator.comparingDouble(BidEntry::offer).reversed();
}