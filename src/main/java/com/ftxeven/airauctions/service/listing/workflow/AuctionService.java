package com.ftxeven.airauctions.service.listing.workflow;

import com.ftxeven.airauctions.api.event.ListingExpireEvent;
import com.ftxeven.airauctions.api.event.ListingPurchaseEvent;
import com.ftxeven.airauctions.api.event.ListingSoldEvent;
import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.ExpansionsConfig;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingStatus;
import com.ftxeven.airauctions.permission.PermissionTiers;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Notices;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.discord.DiscordService;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.HistoryService;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.ItemDelivery;
import com.ftxeven.airauctions.util.ItemDisplay;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permissible;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

// what is particular to auctions: how long they run, what buying costs, and the sale
public final class AuctionService {

    private final ConfigManager configs;
    private final ListingService listings;
    private final HistoryService history;
    private final EconomyService economy;
    private final PlayerService players;
    private final Notices notices;
    private final DiscordService discord;

    public AuctionService(ConfigManager configs,
                          ListingService listings,
                          HistoryService history,
                          EconomyService economy,
                          PlayerService players,
                          Notices notices,
                          DiscordService discord) {
        this.configs = configs;
        this.listings = listings;
        this.history = history;
        this.economy = economy;
        this.players = players;
        this.notices = notices;
        this.discord = discord;
    }

    // Lifetime

    public Instant expiresAt(Permissible seller,
                             Instant from) {
        double seconds = PermissionTiers.resolveUnlimitedTier(
                seller, Permissions.Bypass.EXPIRE_TIME, configs.main().auctions().lifetime());

        return seconds < 0 ? Listing.NEVER_EXPIRES : from.plusSeconds((long) seconds);
    }

    public String previewExpires(Player seller) {
        return TimeFormatter.durationOrNever(
                expiresAt(seller, Instant.now()), configs.main().formatting(), configs.lang());
    }

    // Checks

    public Outcome<Void> checkPurchase(Player buyer,
                                       Listing.Auction auction) {
        return checkPurchase(buyer, auction, auction.remainingAmount());
    }

    public Outcome<Void> checkPurchase(Player buyer,
                                       Listing.Auction auction,
                                       int amount) {
        Outcome<Void> open = checkOpen(buyer, auction);

        if (!open.ok()) {
            return open;
        }

        if (amount <= 0 || amount > auction.remainingAmount()) {
            return Outcome.denied(Denial.INVALID_AMOUNT);
        }

        Listing.Info info = auction.info();
        EconomyProvider provider = economy.get(info.economy()).orElseThrow();
        double price = quote(auction, amount, provider).price();
        double minPartial = economy.minPartialPrice();

        if (amount < auction.remainingAmount() && price < minPartial) {
            Map<String, String> placeholders = new HashMap<>();
            economy.formatInto(placeholders, "min", info.economy(), minPartial);
            return Outcome.denied("auctions.purchase.errors.below-min-price", placeholders);
        }

        return checkFunds(buyer, provider, price)
                .then(() -> checkRoom(buyer, auction, amount));
    }

    // whether the amount selection may be opened
    public Outcome<Void> checkBuyAmount(Player buyer,
                                        Listing.Auction auction) {
        if (configs.expansions().economy().buyCheck() == ExpansionsConfig.BuyCheck.FULL) {
            return checkPurchase(buyer, auction);
        }

        Outcome<Void> open = checkOpen(buyer, auction);

        if (!open.ok()) {
            return open;
        }

        EconomyProvider provider = economy.get(auction.info().economy()).orElseThrow();
        double cheapest = Math.min(
                remainingValue(auction),
                Math.max(quote(auction, 1, provider).price(), economy.minPartialPrice()));

        return checkFunds(buyer, provider, cheapest)
                .then(() -> checkRoom(buyer, auction, 1));
    }

    public boolean usesAmountSelection(Listing.Auction auction) {
        return auction.remainingAmount() >= configs.expansions().economy().buyAmountTrigger();
    }

    // Buying

    public Outcome<Void> purchase(Player buyer,
                                  Listing.Auction snapshot,
                                  int amount) {
        // priced and taken from the listing as it is now, not as the caller last saw it
        Listing.Auction auction = listings.findAuction(snapshot.info().id()).orElse(null);

        if (auction == null) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        Outcome<Void> check = checkPurchase(buyer, auction, amount);

        if (!check.ok()) {
            return check;
        }

        Listing.Info info = auction.info();
        EconomyProvider provider = economy.get(info.economy()).orElseThrow();
        Quote quote = quote(auction, amount, provider);

        if (!new ListingPurchaseEvent(buyer, auction, amount, quote.price()).callEvent()) {
            return Outcome.denied(Denial.CANCELLED);
        }

        if (!provider.withdraw(buyer, quote.price())) {
            return Outcome.denied("auctions.purchase.errors.withdraw-failed");
        }

        // the event or the economy plugin may have filled the inventory, so look again before taking stock
        Outcome<Void> room = checkRoom(buyer, auction, amount);

        if (!room.ok()) {
            players.refund(buyer.getUniqueId(), info.economy(), quote.price());
            return room;
        }

        Listing.Auction sold = listings.reduceStock(auction, amount).orElse(null);

        if (sold == null) { // another buyer got there first
            players.refund(buyer.getUniqueId(), info.economy(), quote.price());
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        ItemDelivery.Result delivery = listings.give(buyer, info.item(), amount);

        recordSale(info, buyer.getUniqueId(), amount, quote);
        players.payout(info.seller(), info.economy(), quote.payout());
        announceSale(info, buyer, amount, sold.remainingAmount(), quote, delivery);
        new ListingSoldEvent(auction, buyer.getUniqueId(), amount, quote.price(), quote.tax()).callEvent();

        return Outcome.success();
    }

    public void recordSale(Listing.Info info,
                           UUID buyer,
                           int amount,
                           Quote quote) {
        history.record(new HistoryEntry.Auction(
                new HistoryEntry.Info(
                        info.id(),
                        info.seller(),
                        buyer,
                        info.item(),
                        amount,
                        info.economy(),
                        0,
                        quote.tax(),
                        info.category(),
                        info.searchName(),
                        info.createdAt(),
                        Instant.now()),
                quote.price()));
    }

    public Quote quote(Listing.Auction auction,
                       int amount,
                       EconomyProvider provider) {
        Listing.Info info = auction.info();
        int soldBefore = info.amount() - auction.remainingAmount();
        int soldAfter = soldBefore + amount;

        double price = slice(auction.price(), soldBefore, soldAfter, info.amount(), provider);
        double tax = slice(info.tax(), soldBefore, soldAfter, info.amount(), provider);

        return new Quote(price, tax, price - tax);
    }

    public double remainingValue(Listing.Auction auction) {
        Optional<EconomyProvider> provider = economy.get(auction.info().economy());

        if (provider.isPresent()) {
            return quote(auction, auction.remainingAmount(), provider.get()).price();
        }

        int original = auction.info().amount();
        return original <= 0 ? auction.price() : auction.price() * auction.remainingAmount() / original;
    }

    // Expiry

    public void expire(Listing.Auction auction) {
        Listing.Info info = auction.info();

        if (listings.transition(auction, ListingStatus.EXPIRED).isEmpty()) {
            return; // changed or already settled, the next sweep sees it as it is now
        }

        new ListingExpireEvent(auction).callEvent();

        Map<String, String> embed = new HashMap<>();
        economy.formatInto(embed, "price", info.economy(), auction.price());
        discord.post(DiscordService.Event.AUCTION_EXPIRED, info, embed);
    }

    // Internals

    private Outcome<Void> checkOpen(Player buyer,
                                    Listing.Auction auction) {
        Listing.Info info = auction.info();

        if (info.status() != ListingStatus.ACTIVE || economy.get(info.economy()).isEmpty()) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (!configs.main().auctions().allowSelfPurchase() && info.seller().equals(buyer.getUniqueId())) {
            return Outcome.denied("auctions.purchase.errors.self-purchase");
        }

        return Outcome.success();
    }

    private Outcome<Void> checkFunds(Player buyer,
                                     EconomyProvider provider,
                                     double price) {
        return provider.has(buyer, price)
                ? Outcome.success()
                : Outcome.denied(
                "auctions.purchase.errors.insufficient-funds",
                economy.shortfall(buyer, provider, price));
    }

    private Outcome<Void> checkRoom(Player buyer,
                                    Listing.Auction auction,
                                    int amount) {
        return listings.checkRoom(
                buyer, auction.info().item(), amount, "auctions.purchase.errors.inventory-full");
    }

    private static double slice(double total,
                                int soldBefore,
                                int soldAfter,
                                int original,
                                EconomyProvider provider) {
        return cumulative(total, soldAfter, original, provider) - cumulative(total, soldBefore, original, provider);
    }

    private static double cumulative(double total,
                                     int sold,
                                     int original,
                                     EconomyProvider provider) {
        if (sold >= original) {
            return total;
        }

        double share = total * sold / original;
        return provider.allowDecimals() ? share : Math.round(share);
    }

    private void announceSale(Listing.Info info,
                              Player buyer,
                              int amount,
                              int remaining,
                              Quote quote,
                              ItemDelivery.Result delivery) {
        Map<String, String> toBuyer = ItemDisplay.placeholders(info.item(), amount, configs.lang());
        toBuyer.put("seller", players.name(info.seller()));
        economy.formatInto(toBuyer, "price", info.economy(), quote.price());
        notices.send(buyer, "auctions.purchase.success", toBuyer);

        if (delivery == ItemDelivery.Result.DROPPED) {
            notices.send(buyer, "auctions.purchase.dropped");
        }

        Map<String, String> toSeller = ItemDisplay.placeholders(info.item(), amount, configs.lang());
        toSeller.put("buyer", buyer.getName());
        economy.formatInto(toSeller, "payout", info.economy(), quote.payout());
        economy.formatTax(toSeller, info.economy(), quote.tax());

        if (remaining > 0) {
            toSeller.put("remaining_amount", String.valueOf(remaining));
        }

        notices.send(info.seller(), remaining > 0 ? "auctions.sell.partial-sold" : "auctions.sell.sold", toSeller);

        Map<String, String> embed = new HashMap<>(toSeller);
        embed.putAll(toBuyer);
        discord.post(remaining > 0
                ? DiscordService.Event.AUCTION_PARTIAL_SOLD
                : DiscordService.Event.AUCTION_SOLD, info, embed);
    }

    public record Quote(double price,
                        double tax,
                        double payout) {}
}