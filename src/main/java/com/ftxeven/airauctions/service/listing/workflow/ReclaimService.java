package com.ftxeven.airauctions.service.listing.workflow;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.util.ItemDelivery;
import com.ftxeven.airauctions.util.ItemDisplay;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Map;

// item-handoff a player triggers for themselves: claiming an expired/canceled listing back
// from the seller side, and collecting a won bid out of storage from the bidder side
public final class ReclaimService {

    private final ConfigManager configs;
    private final ListingService listings;
    private final Messenger messenger;

    public ReclaimService(ConfigManager configs,
                          ListingService listings,
                          Messenger messenger) {
        this.configs = configs;
        this.listings = listings;
        this.messenger = messenger;
    }

    // Eligibility

    public Outcome<Void> eligibleToReclaim(ReclaimKind kind,
                                           Player player,
                                           Listing listing) {
        if (!ownsAndActive(kind, player, listing)) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        boolean dropOnFull = configs.main().listings().dropOnFullInventory();
        if (ItemDelivery.rejects(player, listing.info().item(), listing.deliverableAmount(), dropOnFull)) {
            return Outcome.denied(kind.key("errors.inventory-full"));
        }

        return Outcome.success();
    }

    private boolean ownsAndActive(ReclaimKind kind,
                                  Player player,
                                  Listing listing) {
        return owns(kind, player, listing) && kind.scope().statuses().contains(listing.info().status());
    }

    // Single

    public Outcome<ReclaimSuccess> reclaim(ReclaimKind kind,
                                           Player player,
                                           Listing listing) {
        if (eligibleToReclaim(kind, player, listing) instanceof Outcome.Denied<Void> denied) {
            return denied.as();
        }

        Listing.Info info = listing.info();
        int amount = listing.deliverableAmount();
        ItemDelivery.Result delivery = listings.deliver(player, listing);
        if (delivery == ItemDelivery.Result.REJECTED) {
            // eligibleToReclaim already confirmed this fits
            return Outcome.denied(kind.key("errors.inventory-full"));
        }

        messenger.send(player, Message.of(
                configs.lang().get(kind.key("success")),
                ItemDisplay.placeholders(info.item(), amount, configs.lang())));
        if (delivery == ItemDelivery.Result.DROPPED) {
            messenger.send(player, Message.of(configs.lang().get(kind.key("dropped")), Map.of()));
        }

        return Outcome.success(new ReclaimSuccess(amount, delivery));
    }

    // Bulk

    public ReclaimAvailability availability(ReclaimKind kind,
                                            Player player) {
        return availability(kind, player, ListingQuery.owned(player.getUniqueId(), kind.scope()));
    }

    public ReclaimAvailability availability(ReclaimKind kind,
                                            Player player,
                                            ListingQuery query) {
        boolean anyValid = false;
        for (Listing listing : listings.findAll(query)) {
            if (!owns(kind, player, listing) || !listings.belongsToScope(listing, kind.scope())) {
                continue; // not this player's, or already past its purge window
            }

            anyValid = true;
            if (eligibleToReclaim(kind, player, listing).ok()) {
                return new ReclaimAvailability(true, true); // both facets proven, stop scanning
            }
        }

        return new ReclaimAvailability(anyValid, false);
    }

    public ReclaimAllResult reclaimAll(ReclaimKind kind,
                                       Player player) {
        return reclaimAll(kind, player, ListingQuery.owned(player.getUniqueId(), kind.scope()));
    }

    public ReclaimAllResult reclaimAll(ReclaimKind kind,
                                       Player player,
                                       ListingQuery query) {
        List<Listing> owned = listings.findAll(query).stream()
                .filter(listing -> owns(kind, player, listing))
                .toList();
        if (owned.isEmpty()) {
            messenger.send(player, Message.of(configs.lang().get(kind.nothingKey()), Map.of()));
            return new ReclaimAllResult(0, 0, false);
        }

        int reclaimed = 0;
        boolean anyDropped = false;

        for (Listing listing : owned) {
            if (!eligibleToReclaim(kind, player, listing).ok()) {
                continue;
            }

            ItemDelivery.Result delivery = listings.deliver(player, listing);
            if (delivery == ItemDelivery.Result.REJECTED) {
                continue; // inventory filled up mid-batch - leave it for next time
            }

            if (delivery == ItemDelivery.Result.DROPPED) {
                anyDropped = true;
            }

            reclaimed++;
        }

        if (reclaimed > 0) {
            messenger.send(player, Message.of(
                    configs.lang().get(kind.key("success-all")),
                    Map.of("total", String.valueOf(reclaimed))));
            if (anyDropped) {
                messenger.send(player, Message.of(configs.lang().get(kind.key("dropped-all")), Map.of()));
            }
        } else {
            messenger.send(player, Message.of(configs.lang().get(kind.key("errors.inventory-full")), Map.of()));
        }

        return new ReclaimAllResult(owned.size(), reclaimed, anyDropped);
    }

    private boolean owns(ReclaimKind kind,
                         Player player,
                         Listing listing) {
        return switch (kind) {
            case CLAIM -> listing.info().seller().equals(player.getUniqueId());
            case COLLECT -> listing instanceof Listing.Bid bid && player.getUniqueId().equals(bid.currentBidder());
        };
    }

    // Kind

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

        public ListingScope scope() { return scope; }

        public String key(String suffix) { return langPrefix + "." + suffix; }

        public String nothingKey() { return key(nothingSuffix); }

        public String flagName() { return name().toLowerCase(Locale.ROOT); }
    }

    // Result

    public record ReclaimSuccess(int amount,
                                 ItemDelivery.Result delivery) {}

    // available = how many listings matched before this call; reclaimed can be lower when
    // drop-on-full-inventory is off and some items didn't fit
    public record ReclaimAllResult(int available,
                                   int reclaimed,
                                   boolean anyDropped) {}

    public record ReclaimAvailability(boolean anyValid,
                                      boolean anyReclaimable) {

        public Outcome<Void> outcome(ReclaimKind kind) {
            if (!anyValid) {
                return Outcome.denied(kind.nothingKey());
            }

            if (!anyReclaimable) {
                return Outcome.denied(kind.key("errors.inventory-full"));
            }

            return Outcome.success();
        }
    }
}