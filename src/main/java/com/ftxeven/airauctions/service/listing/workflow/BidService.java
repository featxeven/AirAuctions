package com.ftxeven.airauctions.service.listing.workflow;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.database.repository.ListingMetadataResolver;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingStatus;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.discord.DiscordService;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.HistoryService;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.*;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;

public final class BidService {

    // a commit only misses when another change to the same listing landed in between, so this
    // is bounded by how many of those can realistically stack up within a single call
    private static final int MAX_COMMIT_ATTEMPTS = 5;

    private final ConfigManager configs;
    private final HistoryService history;
    private final EconomyService economy;
    private final PlayerService players;
    private final ListingService listings;
    private final Messenger messenger;
    private final DiscordService discord;

    public BidService(ConfigManager configs,
                      HistoryService history,
                      EconomyService economy,
                      PlayerService players,
                      ListingService listings,
                      Messenger messenger,
                      DiscordService discord) {
        this.configs = configs;
        this.history = history;
        this.economy = economy;
        this.players = players;
        this.listings = listings;
        this.messenger = messenger;
        this.discord = discord;
    }

    // Creation

    public Optional<ListingService.Prepared> prepare(Player seller,
                                                     ItemStack item,
                                                     int amount,
                                                     double startingPrice,
                                                     int durationSeconds,
                                                     EconomyProvider provider) {
        EconomyService.ChargeResult fee = economy.fee(seller, provider, startingPrice);
        if (!economy.charge(seller, provider, fee)) {
            return Optional.empty();
        }

        EconomyService.ChargeResult tax = economy.tax(seller, provider, startingPrice);
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(durationSeconds);
        ListingMetadataResolver.Metadata itemMetadata = listings.resolveMetadata(item);

        Listing.Info info = new Listing.Info(
                "",
                seller.getUniqueId(),
                item,
                amount,
                provider.id(),
                fee.amount(),
                tax.amount(),
                tax.rate(),
                itemMetadata.category(),
                itemMetadata.searchName(),
                now,
                expiresAt,
                null,
                ListingStatus.ACTIVE);

        Listing.Bid bid = new Listing.Bid(info, startingPrice, startingPrice, null, 0, 0);

        Map<String, String> placeholders = listings.creationPlaceholders(
                seller,
                item,
                amount,
                provider.id(),
                startingPrice,
                fee);
        placeholders.put(
                "duration",
                TimeFormatter.duration(
                        Duration.ofSeconds(durationSeconds),
                        configs.main().formatting(),
                        configs.lang()));

        return Optional.of(new ListingService.Prepared(bid, Map.copyOf(placeholders)));
    }

    public void announceCreated(Player seller,
                                ListingService.Prepared prepared) {
        notify(seller.getUniqueId(), "bids.create.success", prepared.placeholders());

        Predicate<Player> audience = configs.main().bids().flow().announceToSeller()
                ? Messenger.EVERYONE
                : player -> !player.getUniqueId().equals(seller.getUniqueId());
        messenger.broadcast(
                Message.of(configs.lang().get("bids.create.broadcast"), prepared.placeholders()),
                audience);

        discord.bidCreated((Listing.Bid) prepared.listing(), prepared.placeholders());
    }

    // Eligibility

    public NextOffer nextOfferBounds(Listing.Bid bid) {
        MainConfig.Bids bidsConfig = configs.main().bids();
        double min = bid.hasLeader() ? bid.currentPrice() + bidsConfig.minIncrement() : bid.currentPrice();
        double max = bidsConfig.maxIncrement() < 0
                ? -1
                : bid.currentPrice() + bidsConfig.maxIncrement();
        return new NextOffer(min, max);
    }

    // whether the viewer could bid at all, at the lowest offer the listing takes
    public Outcome<Void> eligibleToBid(Player bidder,
                                       Listing.Bid bid) {
        return eligiblePrelim(bidder, bid)
                .then(() -> eligibleToPay(bidder, bid, nextOfferBounds(bid).min()));
    }

    public Outcome<Void> eligibleToBid(Player bidder,
                                       Listing.Bid bid,
                                       double offer) {
        return eligibleOffer(bidder, bid, offer)
                .then(() -> eligibleToPay(bidder, bid, offer));
    }

    // status/ownership/highest-bidder
    private Outcome<Void> eligiblePrelim(Player bidder,
                                         Listing.Bid bid) {
        Listing.Info info = bid.info();
        if (info.status() != ListingStatus.ACTIVE) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (!configs.main().bids().allowSelfBidding() && info.seller().equals(bidder.getUniqueId())) {
            return Outcome.denied("bids.place.errors.self-bid");
        }

        if (bidder.getUniqueId().equals(bid.currentBidder())) {
            return Outcome.denied("bids.place.errors.already-highest");
        }

        return Outcome.success();
    }

    // the offer itself against this listing state (status, ownership, increment bounds) - no
    // wallet and no storage room, so it can be re-run after the payment has already been taken
    private Outcome<Void> eligibleOffer(Player bidder,
                                        Listing.Bid bid,
                                        double offer) {
        Outcome<Void> prelim = eligiblePrelim(bidder, bid);
        if (!prelim.ok()) {
            return prelim;
        }

        NextOffer bounds = nextOfferBounds(bid);
        if (offer < bounds.min()) {
            return outOfBounds("bids.place.errors.below-minimum", "min_offer", bid, bounds.min());
        }

        if (bounds.max() >= 0 && offer > bounds.max()) {
            return outOfBounds("bids.place.errors.above-maximum", "max_offer", bid, bounds.max());
        }

        return Outcome.success();
    }

    private Outcome<Void> outOfBounds(String langKey,
                                      String placeholder,
                                      Listing.Bid bid,
                                      double bound) {
        Map<String, String> placeholders = new HashMap<>();
        economy.formatInto(placeholders, placeholder, bid.info().economy(), bound);
        return Outcome.denied(langKey, placeholders);
    }

    // the wallet and the storage room, for an offer that is otherwise fine
    private Outcome<Void> eligibleToPay(Player bidder,
                                        Listing.Bid bid,
                                        double offer) {
        String economyId = bid.info().economy();
        Optional<EconomyProvider> provider = economy.get(economyId);
        if (provider.isEmpty()) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (!provider.get().has(bidder, offer)) {
            Map<String, String> placeholders = economy.shortfall(bidder, provider.get(), offer);
            economy.formatInto(placeholders, "offer", economyId, offer);
            return Outcome.denied("bids.place.errors.insufficient-funds", placeholders);
        }

        return eligibleStorageRoom(bidder);
    }

    private Outcome<Void> eligibleStorageRoom(Player bidder) {
        int maxUncollected = configs.main().bids().maxUncollected();
        if (maxUncollected < 0) {
            return Outcome.success();
        }

        int uncollected = listings.count(bidder.getUniqueId(), ListingScope.STORAGE);
        if (uncollected < maxUncollected) {
            return Outcome.success();
        }

        return Outcome.denied("bids.place.errors.storage-limit", Map.of(
                "count", String.valueOf(uncollected),
                "limit", String.valueOf(maxUncollected)));
    }

    // Placing

    public Outcome<PlaceBidSuccess> placeBid(Player bidder,
                                             Listing.Bid snapshot,
                                             double offer) {
        String id = snapshot.info().id();

        Listing.Bid bid = live(id).orElse(null);
        if (bid == null) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (eligibleToBid(bidder, bid, offer) instanceof Outcome.Denied<Void> denied) {
            return denied.as();
        }

        String economyId = bid.info().economy();
        EconomyProvider provider = economy.get(economyId).orElseThrow();

        if (!provider.withdraw(bidder, offer)) {
            return Outcome.denied("auctions.purchase.errors.withdraw-failed");
        }

        for (int attempt = 0; attempt < MAX_COMMIT_ATTEMPTS; attempt++) {
            OptionalInt totalBidders = listings.placeBid(
                    bid,
                    bidder.getUniqueId(),
                    offer,
                    resolveSnipeExpiry(bid.info()));
            if (totalBidders.isPresent()) {
                UUID previousBidder = bid.currentBidder();
                if (previousBidder != null) {
                    players.payout(previousBidder, economyId, bid.currentPrice());
                }

                announcePlaced(bid.info(), bidder, offer, previousBidder, totalBidders.getAsInt());
                return Outcome.success(new PlaceBidSuccess(offer, totalBidders.getAsInt()));
            }

            Listing.Bid fresh = live(id).orElse(null);
            Outcome<Void> recheck = fresh == null
                    ? Outcome.denied(Denial.UNAVAILABLE)
                    : eligibleOffer(bidder, fresh, offer);
            if (recheck instanceof Outcome.Denied<Void> denied) {
                players.payout(bidder.getUniqueId(), economyId, offer);
                return denied.as();
            }

            bid = fresh;
        }

        players.payout(bidder.getUniqueId(), economyId, offer);
        return Outcome.denied(Denial.UNAVAILABLE);
    }

    private Optional<Listing.Bid> live(String id) {
        return listings.find(id)
                .filter(Listing.Bid.class::isInstance)
                .map(Listing.Bid.class::cast);
    }

    private Instant resolveSnipeExpiry(Listing.Info info) {
        MainConfig.Bids bidsConfig = configs.main().bids();
        if (bidsConfig.snipeExtend() < 0) {
            return info.expiresAt();
        }

        Instant now = Instant.now();
        Instant snipeThreshold = info.expiresAt().minusSeconds(bidsConfig.snipeWindow());
        return now.isBefore(snipeThreshold)
                ? info.expiresAt()
                : now.plusSeconds(bidsConfig.snipeExtend());
    }

    // Bid entries

    public PageResult<BidEntry> bidEntries(String listingId,
                                           int page,
                                           int pageSize) {
        return listings.bidEntries(listingId, page, pageSize);
    }

    public OptionalDouble findOffer(Listing.Bid bid,
                                    UUID bidder) {
        int total = bid.totalBidders();
        if (total <= 0) {
            return OptionalDouble.empty();
        }

        return bidEntries(bid.info().id(), 1, total).items().stream()
                .filter(entry -> entry.bidder().equals(bidder))
                .mapToDouble(BidEntry::offer)
                .findFirst();
    }

    // Expiry

    public void expire(Listing.Bid bid) {
        if (bid.currentBidder() == null) {
            listings.transition(bid.info().id(), ListingStatus.EXPIRED);
            discord.bidExpired(bid);
        } else {
            settleWon(bid);
        }
    }

    private void settleWon(Listing.Bid bid) {
        Listing.Info info = bid.info();
        Optional<Instant> endedAt = listings.transition(info.id(), ListingStatus.UNCOLLECTED);
        if (endedAt.isEmpty()) {
            return; // another server already settled this bid
        }

        UUID winner = bid.currentBidder();
        double tax = economy.get(info.economy())
                .map(provider -> economy.finalizeTax(provider, info.taxRate(), info.tax(), bid.currentPrice()))
                .orElse(info.tax());
        double payout = bid.currentPrice() - tax;

        players.payout(info.seller(), info.economy(), payout);

        List<BidEntry> bidders = bidEntries(info.id(), 1, Integer.MAX_VALUE).items();

        history.record(new HistoryEntry.Bid(
                new HistoryEntry.Info(
                        info.id(),
                        info.seller(),
                        winner,
                        info.item(),
                        info.amount(),
                        info.economy(),
                        info.fee(),
                        tax,
                        info.category(),
                        info.searchName(),
                        info.createdAt(),
                        endedAt.get()),
                bid.startingPrice(),
                bid.currentPrice(),
                bid.totalBidders()), bidders);

        settleDelivery(info, bid, bidders, winner, payout, tax, endedAt.get());
    }

    private void settleDelivery(Listing.Info info,
                                Listing.Bid bid,
                                List<BidEntry> bidders,
                                UUID winner,
                                double payout,
                                double tax,
                                Instant endedAt) {
        Player player = Bukkit.getPlayer(winner);
        if (player == null) {
            announceWon(info, bid, bidders, winner, payout, tax, endedAt, Optional.empty());
            return;
        }

        Scheduler.runEntity(
                player,
                () -> announceWon(info, bid, bidders, winner, payout, tax, endedAt, tryInstantDeliver(player, bid)),
                () -> announceWon(info, bid, bidders, winner, payout, tax, endedAt, Optional.empty()));
    }

    private Optional<ItemDelivery.Result> tryInstantDeliver(Player player,
                                                            Listing.Bid bid) {
        if (!configs.main().bids().instantCollect()) {
            return Optional.empty();
        }

        return Optional.of(listings.deliver(player, bid));
    }

    // Messaging

    private void announcePlaced(Listing.Info info,
                                Player bidder,
                                double offer,
                                UUID previousBidder,
                                int totalBidders) {
        Map<String, String> bidderPlaceholders = itemPlaceholders(info);
        bidderPlaceholders.put("seller", players.name(info.seller()));
        economy.formatInto(bidderPlaceholders, "offer", info.economy(), offer);
        notify(bidder.getUniqueId(), "bids.place.success", bidderPlaceholders);

        if (previousBidder != null) {
            Map<String, String> outbidPlaceholders = itemPlaceholders(info);
            outbidPlaceholders.put("bidder", bidder.getName());
            economy.formatInto(outbidPlaceholders, "highest_offer", info.economy(), offer);
            notify(previousBidder, "bids.place.outbid-notify", outbidPlaceholders);
        }

        Map<String, String> sellerPlaceholders = itemPlaceholders(info);
        sellerPlaceholders.put("bidder", bidder.getName());
        economy.formatInto(sellerPlaceholders, "offer", info.economy(), offer);
        notify(info.seller(), "bids.place.seller-notify", sellerPlaceholders);

        discord.bidPlaced(info, bidderPlaceholders, sellerPlaceholders, totalBidders);
    }

    private void announceWon(Listing.Info info,
                             Listing.Bid bid,
                             List<BidEntry> bidders,
                             UUID winner,
                             double payout,
                             double tax,
                             Instant endedAt,
                             Optional<ItemDelivery.Result> delivery) {
        String sellerName = players.name(info.seller());
        String winnerName = players.name(winner);

        Map<String, String> sellerPlaceholders = itemPlaceholders(info);
        sellerPlaceholders.put("bidder", winnerName);
        economy.formatInto(sellerPlaceholders, "payout", info.economy(), payout);
        economy.formatInto(sellerPlaceholders, "tax", info.economy(), tax, EconomyService.ChargeKind.TAX);
        notify(info.seller(), "bids.create.sold", sellerPlaceholders);

        Map<String, String> winnerPlaceholders = itemPlaceholders(info);
        winnerPlaceholders.put("seller", sellerName);
        economy.formatInto(winnerPlaceholders, "offer", info.economy(), bid.currentPrice());
        winnerPlaceholders.put("total_bidders", String.valueOf(bid.totalBidders()));
        winnerPlaceholders.put("purges", purgesPlaceholder(endedAt));
        notify(winner, "bids.end.winner", winnerPlaceholders);
        if (delivery.isPresent() && delivery.get() == ItemDelivery.Result.DROPPED) {
            notify(winner, "bids.end.dropped", Map.of());
        }

        discord.bidEnded(info, sellerPlaceholders, winnerPlaceholders);

        for (BidEntry entry : bidders) {
            if (entry.bidder().equals(winner)) {
                continue;
            }

            Map<String, String> loserPlaceholders = itemPlaceholders(info);
            loserPlaceholders.put("seller", sellerName);
            loserPlaceholders.put("winner", winnerName);
            economy.formatInto(loserPlaceholders, "highest_offer", info.economy(), bid.currentPrice());
            economy.formatInto(loserPlaceholders, "offer", info.economy(), entry.offer());
            loserPlaceholders.put("total_bidders", String.valueOf(bid.totalBidders()));
            notify(entry.bidder(), "bids.end.loser", loserPlaceholders);
        }
    }

    private Map<String, String> itemPlaceholders(Listing.Info info) {
        return ItemDisplay.placeholders(info.item(), info.amount(), configs.lang());
    }

    public String purgesPlaceholder(Instant endedAt) {
        return TimeFormatter.purgesIn(
                endedAt,
                configs.main().bids().collectPurgeDelay(),
                configs.main().formatting(),
                configs.lang());
    }

    private void notify(UUID uuid,
                        String langKey,
                        Map<String, String> placeholders) {
        messenger.send(Bukkit.getPlayer(uuid), Message.of(configs.lang().get(langKey), placeholders));
    }

    // Deletion (admin)

    public boolean delete(Listing.Bid bid) {
        Listing.Info info = bid.info();
        boolean refunded = info.status() == ListingStatus.ACTIVE && bid.currentBidder() != null;
        if (refunded) {
            players.refund(bid.currentBidder(), info.economy(), bid.currentPrice());
        }

        listings.delete(bid);
        return refunded;
    }

    public void delete(Listing.Bid bid,
                       CommandSender admin) {
        boolean refunded = delete(bid);
        listings.notifySellerOfDeletion(bid.info(), admin);
        listings.notifyAdminOfDeletion(bid.info(), admin);
        if (refunded) {
            notifyBidderOfDeletion(bid, admin);
        }

        discord.bidDeleted(bid, admin);
    }

    private void notifyBidderOfDeletion(Listing.Bid bid,
                                        CommandSender admin) {
        Listing.Info info = bid.info();
        UUID bidder = bid.currentBidder();
        if (!listings.deletionFeedbackAllowed(admin, bidder)) {
            return;
        }

        Map<String, String> placeholders = itemPlaceholders(info);
        placeholders.put("player", listings.adminDisplayName(admin));
        economy.formatInto(placeholders, "refund", info.economy(), bid.currentPrice());
        notify(bidder, "bids.end.errors.deleted", placeholders);
    }

    // Result

    public record NextOffer(double min, double max) {}

    public record PlaceBidSuccess(double offer, int totalBidders) {}
}