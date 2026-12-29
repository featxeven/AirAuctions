package com.ftxeven.airauctions.service.listing.workflow;

import com.ftxeven.airauctions.api.event.BidPlaceEvent;
import com.ftxeven.airauctions.api.event.ListingExpireEvent;
import com.ftxeven.airauctions.api.event.ListingSoldEvent;
import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingStatus;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Notices;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.discord.DiscordService;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.HistoryService;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.listing.ListingValidator;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.ItemDelivery;
import com.ftxeven.airauctions.util.ItemDisplay;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.UUID;

// what is particular to bids: offers, placing them, and who wins
public final class BidService {

    // a commit only misses when another bid landed in between, so only so many can stack up
    private static final int MAX_COMMIT_ATTEMPTS = 5;

    private final ConfigManager configs;
    private final ListingService listings;
    private final ListingValidator validator;
    private final HistoryService history;
    private final EconomyService economy;
    private final PlayerService players;
    private final Notices notices;
    private final DiscordService discord;

    public BidService(ConfigManager configs,
                      ListingService listings,
                      ListingValidator validator,
                      HistoryService history,
                      EconomyService economy,
                      PlayerService players,
                      Notices notices,
                      DiscordService discord) {
        this.configs = configs;
        this.listings = listings;
        this.validator = validator;
        this.history = history;
        this.economy = economy;
        this.players = players;
        this.notices = notices;
        this.discord = discord;
    }

    // Offers

    public NextOffer nextOfferBounds(Listing.Bid bid) {
        MainConfig.Bids config = configs.main().bids();
        double min = bid.hasLeader() ? bid.currentPrice() + config.minIncrement() : bid.currentPrice();
        double max = config.maxIncrement() < 0 ? -1 : bid.currentPrice() + config.maxIncrement();

        return new NextOffer(min, max);
    }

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

    // Checks

    // whether the player could bid at all, at the lowest offer the listing takes
    public Outcome<Void> checkBid(Player bidder,
                                  Listing.Bid bid) {
        return checkOpen(bidder, bid)
                .then(() -> checkFunds(bidder, bid, nextOfferBounds(bid).min()));
    }

    public Outcome<Void> checkBid(Player bidder,
                                  Listing.Bid bid,
                                  double offer) {
        return checkOffer(bidder, bid, offer)
                .then(() -> checkFunds(bidder, bid, offer));
    }

    // Placing

    public Outcome<Void> placeBid(Player bidder,
                                  Listing.Bid snapshot,
                                  double offer) {
        String id = snapshot.info().id();
        Listing.Bid bid = listings.findBid(id).orElse(null);

        if (bid == null) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        Outcome<Void> check = checkBid(bidder, bid, offer);

        if (!check.ok()) {
            return check;
        }

        if (!new BidPlaceEvent(bidder, bid, offer).callEvent()) {
            return Outcome.denied(Denial.CANCELLED);
        }

        UUID uuid = bidder.getUniqueId();
        String economyId = bid.info().economy();

        if (!economy.get(economyId).orElseThrow().withdraw(bidder, offer)) {
            return Outcome.denied("auctions.purchase.errors.withdraw-failed");
        }

        for (int attempt = 0; attempt < MAX_COMMIT_ATTEMPTS; attempt++) {
            Listing.Bid placed = listings.placeBid(bid, uuid, offer, snipeExpiry(bid.info())).orElse(null);

            if (placed != null) {
                if (bid.hasLeader()) {
                    players.refund(bid.currentBidder(), economyId, bid.currentPrice());
                }

                announcePlaced(bid, bidder, offer, placed.totalBidders());
                return Outcome.success();
            }

            // the money is already taken, so only the offer itself is checked again
            bid = listings.findBid(id).orElse(null);
            check = bid == null ? Outcome.denied(Denial.UNAVAILABLE) : checkOffer(bidder, bid, offer);

            if (!check.ok()) {
                break;
            }
        }

        players.refund(uuid, economyId, offer);
        return check.ok() ? Outcome.denied(Denial.UNAVAILABLE) : check;
    }

    // Ending

    public void expire(Listing.Bid bid) {
        Listing.Info info = bid.info();
        ListingStatus status = bid.hasLeader() ? ListingStatus.UNCOLLECTED : ListingStatus.EXPIRED;
        Listing.Bid ended = listings.transition(bid, status).orElse(null);

        if (ended == null) {
            return; // changed or already settled, the next sweep sees it as it is now
        }

        if (ended.hasLeader()) {
            settle(bid, ended);
            return;
        }

        new ListingExpireEvent(bid).callEvent();

        Map<String, String> embed = new HashMap<>();
        economy.formatInto(embed, "price", info.economy(), bid.startingPrice());
        discord.post(DiscordService.Event.BID_EXPIRED, info, embed);
    }

    public String purgesPlaceholder(Instant endedAt) {
        return TimeFormatter.purgesIn(
                endedAt, configs.main().bids().collectPurgeDelay(), configs.main().formatting(), configs.lang());
    }

    // Internals

    private Outcome<Void> checkOpen(Player bidder,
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

        return validator.checkTrader(bidder);
    }

    private Outcome<Void> checkOffer(Player bidder,
                                     Listing.Bid bid,
                                     double offer) {
        Outcome<Void> open = checkOpen(bidder, bid);

        if (!open.ok()) {
            return open;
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

    // the wallet, and room in storage for one more win
    private Outcome<Void> checkFunds(Player bidder,
                                     Listing.Bid bid,
                                     double offer) {
        String economyId = bid.info().economy();
        EconomyProvider provider = economy.get(economyId).orElse(null);

        if (provider == null) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (!provider.has(bidder, offer)) {
            Map<String, String> placeholders = economy.shortfall(bidder, provider, offer);
            economy.formatInto(placeholders, "offer", economyId, offer);
            return Outcome.denied("bids.place.errors.insufficient-funds", placeholders);
        }

        int limit = configs.main().bids().maxUncollected();

        if (limit < 0) {
            return Outcome.success();
        }

        int held = listings.count(bidder.getUniqueId(), ListingScope.STORAGE);

        return held < limit
                ? Outcome.success()
                : Outcome.denied("bids.place.errors.storage-limit", Map.of(
                "count", String.valueOf(held),
                "limit", String.valueOf(limit)));
    }

    private Instant snipeExpiry(Listing.Info info) {
        MainConfig.Bids config = configs.main().bids();

        if (config.snipeExtend() < 0) {
            return info.expiresAt();
        }

        Instant now = Instant.now();

        return now.isBefore(info.expiresAt().minusSeconds(config.snipeWindow()))
                ? info.expiresAt()
                : now.plusSeconds(config.snipeExtend());
    }

    // 'live' is the listing as it was while on sale, 'ended' as it is stored now
    private void settle(Listing.Bid live,
                        Listing.Bid ended) {
        Listing.Info info = ended.info();
        double tax = economy.get(info.economy())
                .map(provider -> economy.finalizeTax(provider, info.taxRate(), info.tax(), ended.currentPrice()))
                .orElse(info.tax());

        players.payout(info.seller(), info.economy(), ended.currentPrice() - tax);

        List<BidEntry> bidders = bidEntries(info.id(), 1, Integer.MAX_VALUE).items();

        history.record(new HistoryEntry.Bid(
                new HistoryEntry.Info(
                        info.id(),
                        info.seller(),
                        ended.currentBidder(),
                        info.item(),
                        info.amount(),
                        info.economy(),
                        info.fee(),
                        tax,
                        info.category(),
                        info.searchName(),
                        info.createdAt(),
                        info.endedAt()),
                ended.startingPrice(),
                ended.currentPrice(),
                ended.totalBidders()), bidders);

        new ListingSoldEvent(live, ended.currentBidder(), info.amount(), ended.currentPrice(), tax).callEvent();

        Win win = new Win(ended, bidders, tax, info.endedAt());
        Player winner = Bukkit.getPlayer(ended.currentBidder());

        if (winner == null) {
            announceWon(win, false);
            return;
        }

        Scheduler.runEntity(
                winner,
                () -> announceWon(win, configs.main().bids().instantCollect()
                        && listings.deliver(winner, ended)
                        .filter(result -> result == ItemDelivery.Result.DROPPED)
                        .isPresent()),
                () -> announceWon(win, false));
    }

    private void announcePlaced(Listing.Bid previous,
                                Player bidder,
                                double offer,
                                int totalBidders) {
        Listing.Info info = previous.info();

        Map<String, String> toBidder = itemPlaceholders(info);
        toBidder.put("seller", players.name(info.seller()));
        economy.formatInto(toBidder, "offer", info.economy(), offer);
        notices.send(bidder, "bids.place.success", toBidder);

        if (previous.hasLeader()) {
            Map<String, String> outbid = itemPlaceholders(info);
            outbid.put("bidder", bidder.getName());
            economy.formatInto(outbid, "highest_offer", info.economy(), offer);
            notices.send(previous.currentBidder(), "bids.place.outbid-notify", outbid);
        }

        Map<String, String> toSeller = itemPlaceholders(info);
        toSeller.put("bidder", bidder.getName());
        economy.formatInto(toSeller, "offer", info.economy(), offer);
        notices.send(info.seller(), "bids.place.seller-notify", toSeller);

        Map<String, String> embed = new HashMap<>(toBidder);
        embed.putAll(toSeller);
        embed.put("price", toBidder.get("offer"));
        embed.put("bid", toBidder.get("offer"));
        embed.put("bid_count", String.valueOf(totalBidders));
        discord.post(DiscordService.Event.BID_PLACED, info, embed);
    }

    private void announceWon(Win win,
                             boolean dropped) {
        Listing.Bid bid = win.bid();
        Listing.Info info = bid.info();
        UUID winner = bid.currentBidder();
        String sellerName = players.name(info.seller());
        String winnerName = players.name(winner);

        Map<String, String> toSeller = itemPlaceholders(info);
        toSeller.put("bidder", winnerName);
        economy.formatInto(toSeller, "payout", info.economy(), bid.currentPrice() - win.tax());
        economy.formatTax(toSeller, info.economy(), win.tax());
        notices.send(info.seller(), "bids.create.sold", toSeller);

        Map<String, String> toWinner = itemPlaceholders(info);
        toWinner.put("seller", sellerName);
        economy.formatInto(toWinner, "offer", info.economy(), bid.currentPrice());
        toWinner.put("total_bidders", String.valueOf(bid.totalBidders()));
        toWinner.put("purges", purgesPlaceholder(win.endedAt()));
        notices.send(winner, "bids.end.winner", toWinner);

        if (dropped) {
            notices.send(winner, "bids.end.dropped", Map.of());
        }

        Map<String, String> embed = new HashMap<>(toWinner);
        embed.putAll(toSeller);
        embed.put("winner", winnerName);
        embed.put("price", toWinner.get("offer"));
        embed.put("bid", toWinner.get("offer"));
        embed.put("bid_count", toWinner.get("total_bidders"));
        discord.post(DiscordService.Event.BID_ENDED, info, embed);

        for (BidEntry entry : win.bidders()) {
            if (entry.bidder().equals(winner)) {
                continue;
            }

            Map<String, String> toLoser = itemPlaceholders(info);
            toLoser.put("seller", sellerName);
            toLoser.put("winner", winnerName);
            economy.formatInto(toLoser, "highest_offer", info.economy(), bid.currentPrice());
            economy.formatInto(toLoser, "offer", info.economy(), entry.offer());
            toLoser.put("total_bidders", String.valueOf(bid.totalBidders()));
            notices.send(entry.bidder(), "bids.end.loser", toLoser);
        }
    }

    private Map<String, String> itemPlaceholders(Listing.Info info) {
        return ItemDisplay.placeholders(info.item(), info.amount(), configs.lang());
    }

    public record NextOffer(double min, double max) {}

    private record Win(Listing.Bid bid,
                       List<BidEntry> bidders,
                       double tax,
                       Instant endedAt) {}
}