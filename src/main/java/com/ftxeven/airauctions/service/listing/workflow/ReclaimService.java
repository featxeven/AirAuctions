package com.ftxeven.airauctions.service.listing.workflow;

import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Notices;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.util.ItemDelivery;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Map;

// taking items back: a seller claiming an expired or cancelled listing, a bidder collecting a won one
public final class ReclaimService {

    private final ListingService listings;
    private final Notices notices;

    public ReclaimService(ListingService listings,
                          Notices notices) {
        this.listings = listings;
        this.notices = notices;
    }

    // Single

    public Outcome<Void> checkReclaim(ReclaimKind kind,
                                      Player player,
                                      Listing listing) {
        if (!owns(kind, player, listing) || !kind.scope().statuses().contains(listing.info().status())) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        return listings.checkRoom(
                player, listing.info().item(), listing.deliverableAmount(), kind.key("errors.inventory-full"));
    }

    public Outcome<Void> reclaim(ReclaimKind kind,
                                 Player player,
                                 Listing listing) {
        Outcome<Void> check = checkReclaim(kind, player, listing);

        if (!check.ok()) {
            return check;
        }

        return listings.handOver(player, listing,
                kind.key("success"), kind.key("dropped"), kind.key("errors.inventory-full"));
    }

    // Bulk

    public ReclaimAvailability availability(ReclaimKind kind,
                                            Player player,
                                            ListingQuery query) {
        boolean anyValid = false;

        for (Listing listing : listings.findAll(query)) {
            if (!owns(kind, player, listing) || !listings.belongsToScope(listing, kind.scope())) {
                continue; // not this player's, or past its purge window
            }

            anyValid = true;

            if (checkReclaim(kind, player, listing).ok()) {
                return new ReclaimAvailability(true, true);
            }
        }

        return new ReclaimAvailability(anyValid, false);
    }

    public void reclaimAll(ReclaimKind kind,
                           Player player,
                           ListingQuery query) {
        List<Listing> owned = listings.findAll(query).stream()
                .filter(listing -> owns(kind, player, listing))
                .toList();

        if (owned.isEmpty()) {
            notices.send(player, kind.nothingKey());
            return;
        }

        int reclaimed = 0;
        boolean dropped = false;

        for (Listing listing : owned) {
            if (!checkReclaim(kind, player, listing).ok()) {
                continue;
            }

            ItemDelivery.Result delivery = listings.deliver(player, listing)
                    .orElse(ItemDelivery.Result.REJECTED);

            if (delivery != ItemDelivery.Result.REJECTED) {
                reclaimed++;
                dropped |= delivery == ItemDelivery.Result.DROPPED;
            }
        }

        if (reclaimed == 0) {
            notices.send(player, kind.key("errors.inventory-full"));
            return;
        }

        notices.send(player, kind.key("success-all"), Map.of("total", String.valueOf(reclaimed)));

        if (dropped) {
            notices.send(player, kind.key("dropped-all"));
        }
    }

    private static boolean owns(ReclaimKind kind,
                                Player player,
                                Listing listing) {
        return switch (kind) {
            case CLAIM -> listing.info().seller().equals(player.getUniqueId());
            case COLLECT -> listing instanceof Listing.Bid bid && player.getUniqueId().equals(bid.currentBidder());
        };
    }

    // Types

    public enum ReclaimKind {

        CLAIM(ListingScope.EXPIRED, "listings.claim", "errors.nothing-to-claim"),
        COLLECT(ListingScope.STORAGE, "bids.collect", "errors.nothing-to-collect");

        private final ListingScope scope;
        private final String langPrefix;
        private final String nothingSuffix;

        ReclaimKind(ListingScope scope,
                    String langPrefix,
                    String nothingSuffix) {
            this.scope = scope;
            this.langPrefix = langPrefix;
            this.nothingSuffix = nothingSuffix;
        }

        public ListingScope scope() {
            return scope;
        }

        public String key(String suffix) {
            return langPrefix + "." + suffix;
        }

        public String nothingKey() {
            return key(nothingSuffix);
        }

        public String flagName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record ReclaimAvailability(boolean anyValid,
                                      boolean anyReclaimable) {

        public Outcome<Void> outcome(ReclaimKind kind) {
            if (!anyValid) {
                return Outcome.denied(kind.nothingKey());
            }

            return anyReclaimable
                    ? Outcome.success()
                    : Outcome.denied(kind.key("errors.inventory-full"));
        }
    }
}