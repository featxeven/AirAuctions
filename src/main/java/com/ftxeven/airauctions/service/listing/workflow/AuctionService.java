package com.ftxeven.airauctions.service.listing.workflow;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.ExpansionsConfig;
import com.ftxeven.airauctions.database.repository.ListingMetadataResolver;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingStatus;
import com.ftxeven.airauctions.permission.PermissionTiers;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.discord.DiscordService;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.HistoryService;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.ItemDelivery;
import com.ftxeven.airauctions.util.ItemDisplay;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.Permissible;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Predicate;

public final class AuctionService {

    private final ConfigManager configs;
    private final HistoryService history;
    private final EconomyService economy;
    private final PlayerService players;
    private final ListingService listings;
    private final Messenger messenger;
    private final DiscordService discord;

    public AuctionService(ConfigManager configs,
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

    public String previewExpires(Player seller) {
        return formatExpiry(resolveExpiry(seller, Instant.now()));
    }

    public Optional<ListingService.Prepared> prepare(Player seller,
                                                     ItemStack item,
                                                     int amount,
                                                     double price,
                                                     EconomyProvider provider) {
        EconomyService.ChargeResult fee = economy.fee(seller, provider, price);
        if (!economy.charge(seller, provider, fee)) {
            return Optional.empty();
        }

        EconomyService.ChargeResult tax = economy.tax(seller, provider, price);
        Instant now = Instant.now();
        Optional<Instant> expiresAt = resolveExpiry(seller, now);
        ListingMetadataResolver.Metadata itemMetadata = listings.resolveMetadata(item);

        Listing.Info info = new Listing.Info(
                "",
                seller.getUniqueId(),
                item,
                amount,
                provider.id(),
                fee.amount(),
                tax.amount(),
                -1,
                itemMetadata.category(),
                itemMetadata.searchName(),
                now,
                expiresAt.orElse(Listing.NEVER_EXPIRES),
                null,
                ListingStatus.ACTIVE);

        Listing.Auction auction = new Listing.Auction(info, price, amount);

        Map<String, String> placeholders = listings.creationPlaceholders(
                seller,
                item,
                amount,
                provider.id(),
                price,
                fee);
        placeholders.put("expires", formatExpiry(expiresAt));

        return Optional.of(new ListingService.Prepared(auction, Map.copyOf(placeholders)));
    }

    public void announceCreated(Player seller,
                                ListingService.Prepared prepared) {
        messenger.send(seller, Message.of(configs.lang().get("auctions.sell.success"), prepared.placeholders()));

        Predicate<Player> audience = configs.main().auctions().flow().announceToSeller()
                ? Messenger.EVERYONE
                : player -> !player.getUniqueId().equals(seller.getUniqueId());
        messenger.broadcast(
                Message.of(configs.lang().get("auctions.sell.broadcast"), prepared.placeholders()),
                audience);

        discord.auctionCreated((Listing.Auction) prepared.listing(), prepared.placeholders());
    }

    private Optional<Instant> resolveExpiry(Permissible seller,
                                            Instant now) {
        double seconds = PermissionTiers.resolveUnlimitedTier(
                seller,
                Permissions.Bypass.EXPIRE_TIME,
                configs.main().auctions().lifetime());

        return seconds < 0
                ? Optional.empty()
                : Optional.of(now.plusSeconds((long) seconds));
    }

    private String formatExpiry(Optional<Instant> expiresAt) {
        return TimeFormatter.durationOrNever(expiresAt.orElse(null), configs.main().formatting(), configs.lang());
    }

    // Eligibility

    public Outcome<Void> eligibleToPurchase(Player buyer,
                                            Listing.Auction auction,
                                            int amount) {
        Outcome<Void> gate = preflight(buyer, auction);
        if (!gate.ok()) {
            return gate;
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

        return affordable(buyer, provider, price)
                .then(() -> roomFor(buyer, info.item(), amount));
    }

    public Outcome<Void> eligibleToPurchase(Player buyer,
                                            Listing.Auction auction) {
        return eligibleToPurchase(buyer, auction, auction.remainingAmount());
    }

    public Outcome<Void> eligibleToOpenBuyAmount(Player buyer,
                                                 Listing.Auction auction) {
        if (configs.expansions().economy().buyCheck() == ExpansionsConfig.BuyCheck.FULL) {
            return eligibleToPurchase(buyer, auction);
        }

        Outcome<Void> gate = preflight(buyer, auction);
        if (!gate.ok()) {
            return gate;
        }

        EconomyProvider provider = economy.get(auction.info().economy()).orElseThrow();

        return affordable(buyer, provider, minimumPurchasePrice(auction, provider))
                .then(() -> roomFor(buyer, auction.info().item(), 1));
    }

    private Outcome<Void> preflight(Player buyer,
                                    Listing.Auction auction) {
        Listing.Info info = auction.info();
        if (info.status() != ListingStatus.ACTIVE) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (!configs.main().auctions().allowSelfPurchase() && info.seller().equals(buyer.getUniqueId())) {
            return Outcome.denied("auctions.purchase.errors.self-purchase");
        }

        if (economy.get(info.economy()).isEmpty()) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        return Outcome.success();
    }

    private Outcome<Void> affordable(Player buyer,
                                     EconomyProvider provider,
                                     double price) {
        return provider.has(buyer, price)
                ? Outcome.success()
                : Outcome.denied(
                "auctions.purchase.errors.insufficient-funds",
                economy.shortfall(buyer, provider, price));
    }

    private Outcome<Void> roomFor(Player buyer,
                                  ItemStack item,
                                  int amount) {
        return ItemDelivery.rejects(buyer, item, amount, configs.main().listings().dropOnFullInventory())
                ? Outcome.denied("auctions.purchase.errors.inventory-full")
                : Outcome.success();
    }

    private double minimumPurchasePrice(Listing.Auction auction,
                                        EconomyProvider provider) {
        double remaining = remainingValue(auction);
        double onePrice = quote(auction, 1, provider).price();
        return Math.min(remaining, Math.max(onePrice, economy.minPartialPrice()));
    }

    public boolean usesAmountSelection(Listing.Auction auction) {
        return auction.remainingAmount() >= configs.expansions().economy().buyAmountTrigger();
    }

    // Purchase

    public Outcome<PurchaseSuccess> purchase(Player buyer,
                                             Listing.Auction auction,
                                             int amount) {
        if (eligibleToPurchase(buyer, auction, amount) instanceof Outcome.Denied<Void> denied) {
            return denied.as();
        }

        Listing.Info info = auction.info();
        EconomyProvider provider = economy.get(info.economy()).orElseThrow();
        Quote quote = quote(auction, amount, provider);

        if (!provider.withdraw(buyer, quote.price())) {
            return Outcome.denied("auctions.purchase.errors.withdraw-failed");
        }

        OptionalInt remainingAfter = listings.reduceStock(info.id(), amount);
        if (remainingAfter.isEmpty()) {
            // lost the race to another buyer between the eligibility check above and here
            players.payout(buyer.getUniqueId(), info.economy(), quote.price());
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        int remaining = remainingAfter.getAsInt();
        if (remaining <= 0) {
            listings.transition(info.id(), ListingStatus.ENDED);
        }

        ItemDelivery.Result delivery = ItemDelivery.give(
                buyer,
                info.item(),
                amount,
                configs.main().listings().dropOnFullInventory());
        if (delivery == ItemDelivery.Result.REJECTED) {
            players.payout(buyer.getUniqueId(), info.economy(), quote.price());
            return Outcome.denied("auctions.purchase.errors.inventory-full");
        }

        history.record(new HistoryEntry.Auction(
                new HistoryEntry.Info(
                        info.id(),
                        info.seller(),
                        buyer.getUniqueId(),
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

        players.payout(info.seller(), info.economy(), quote.payout());

        announcePurchased(info, buyer, amount, remaining, quote, delivery);

        return Outcome.success(new PurchaseSuccess(
                amount,
                remaining,
                quote.price(),
                quote.tax(),
                quote.payout()));
    }

    public Quote quote(Listing.Auction auction,
                       int amount,
                       EconomyProvider provider) {
        Listing.Info info = auction.info();
        int originalAmount = info.amount();
        int soldBefore = originalAmount - auction.remainingAmount();
        int soldAfter = soldBefore + amount;

        double price = slice(auction.price(), soldBefore, soldAfter, originalAmount, provider);
        double tax = slice(info.tax(), soldBefore, soldAfter, originalAmount, provider);

        return new Quote(price, tax, price - tax);
    }

    public double remainingValue(Listing.Auction auction) {
        Optional<EconomyProvider> provider = economy.get(auction.info().economy());
        if (provider.isPresent()) {
            return quote(auction, auction.remainingAmount(), provider.get()).price();
        }

        int originalAmount = auction.info().amount();
        return originalAmount <= 0
                ? auction.price()
                : auction.price() * auction.remainingAmount() / originalAmount;
    }

    private double slice(double total,
                         int soldBefore,
                         int soldAfter,
                         int originalAmount,
                         EconomyProvider provider) {
        return cumulative(total, soldAfter, originalAmount, provider)
                - cumulative(total, soldBefore, originalAmount, provider);
    }

    private double cumulative(double total,
                              int sold,
                              int originalAmount,
                              EconomyProvider provider) {
        if (sold >= originalAmount) {
            return total;
        }

        double share = total * sold / originalAmount;
        return provider.allowDecimals() ? share : Math.round(share);
    }

    // Messaging

    private void announcePurchased(Listing.Info info,
                                   Player buyer,
                                   int amount,
                                   int remainingAfter,
                                   Quote quote,
                                   ItemDelivery.Result delivery) {
        Map<String, String> buyerPlaceholders = ItemDisplay.placeholders(info.item(), amount, configs.lang());
        buyerPlaceholders.put("seller", players.name(info.seller()));
        economy.formatInto(buyerPlaceholders, "price", info.economy(), quote.price());
        messenger.send(buyer, Message.of(configs.lang().get("auctions.purchase.success"), buyerPlaceholders));
        if (delivery == ItemDelivery.Result.DROPPED) {
            messenger.send(buyer, Message.of(configs.lang().get("auctions.purchase.dropped"), Map.of()));
        }

        Map<String, String> sellerPlaceholders = ItemDisplay.placeholders(info.item(), amount, configs.lang());
        sellerPlaceholders.put("buyer", buyer.getName());
        economy.formatInto(sellerPlaceholders, "payout", info.economy(), quote.payout());
        economy.formatInto(
                sellerPlaceholders,
                "tax",
                info.economy(),
                quote.tax(),
                EconomyService.ChargeKind.TAX);

        String key = "auctions.sell.sold";
        if (remainingAfter > 0) {
            sellerPlaceholders.put("remaining_amount", String.valueOf(remainingAfter));
            key = "auctions.sell.partial-sold";
        }
        messenger.send(Bukkit.getPlayer(info.seller()), Message.of(configs.lang().get(key), sellerPlaceholders));

        discord.auctionSold(info, buyerPlaceholders, sellerPlaceholders, remainingAfter);
    }

    // Expiry

    public void expire(Listing.Auction auction) {
        listings.transition(auction.info().id(), ListingStatus.EXPIRED);
        discord.auctionExpired(auction);
    }

    // Deletion (admin)

    public void delete(Listing.Auction auction,
                       CommandSender admin) {
        listings.delete(auction);
        listings.notifySellerOfDeletion(auction.info(), admin);
        listings.notifyAdminOfDeletion(auction.info(), admin);
        discord.auctionDeleted(auction, admin);
    }

    // Result

    public record Quote(double price,
                        double tax,
                        double payout) {}

    public record PurchaseSuccess(int amount,
                                  int remainingAfter,
                                  double price,
                                  double tax,
                                  double payout) {}
}