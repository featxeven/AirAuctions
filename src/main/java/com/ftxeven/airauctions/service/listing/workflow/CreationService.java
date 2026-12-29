package com.ftxeven.airauctions.service.listing.workflow;

import com.ftxeven.airauctions.api.event.ListingCreateEvent;
import com.ftxeven.airauctions.api.event.ListingCreatedEvent;
import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.util.ItemWithdrawal;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.database.repository.ListingMetadataResolver;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.model.ListingStatus;
import com.ftxeven.airauctions.model.ListingType;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Notices;
import com.ftxeven.airauctions.service.discord.DiscordService;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.listing.ListingValidator;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.ItemDisplay;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.Permissible;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

// the one way a listing comes to be, whether a command or a GUI asked for it
public final class CreationService {

    private final ConfigManager configs;
    private final ListingService listings;
    private final ListingValidator validator;
    private final AuctionService auctions;
    private final EconomyService economy;
    private final PlayerService players;
    private final Notices notices;
    private final DiscordService discord;

    public CreationService(ConfigManager configs,
                           ListingService listings,
                           ListingValidator validator,
                           AuctionService auctions,
                           EconomyService economy,
                           PlayerService players,
                           Notices notices,
                           DiscordService discord) {
        this.configs = configs;
        this.listings = listings;
        this.validator = validator;
        this.auctions = auctions;
        this.economy = economy;
        this.players = players;
        this.notices = notices;
        this.discord = discord;
    }

    // checks, charges, stores and takes the item, telling the seller whatever stops it.
    // 'base' holds what a refusal can use besides its own values. Call on the seller's thread
    public void create(Player seller,
                       ListingDraft draft,
                       Map<String, String> base) {
        ListingDraft terms = draft.copy(); // what is checked is what gets listed

        if (notices.report(seller, validator.checkList(seller, terms), base)) {
            return;
        }

        validator.checkLimitsAsync(seller, limits -> {
            if (!notices.report(seller, limits, base)) {
                commit(seller, terms);
            }
        });
    }

    // a listing that isn't stored yet, carrying the charges 'seller' pays on it
    public Listing assemble(Permissible seller,
                            UUID sellerId,
                            ListingDraft draft,
                            EconomyProvider provider,
                            Instant createdAt,
                            Instant expiresAt) {
        boolean auction = draft.type() == ListingType.AUCTION;
        ItemStack item = draft.asStack();
        EconomyService.ChargeResult tax = economy.tax(seller, provider, draft.price());
        ListingMetadataResolver.Metadata metadata = listings.resolveMetadata(item);

        Listing.Info info = new Listing.Info(
                "",
                sellerId,
                item,
                draft.amount(),
                provider.id(),
                economy.fee(seller, provider, draft.price()).amount(),
                tax.amount(),
                auction ? -1 : tax.rate(),
                metadata.category(),
                metadata.searchName(),
                createdAt,
                expiresAt,
                null,
                ListingStatus.ACTIVE);

        return auction
                ? new Listing.Auction(info, draft.price(), draft.amount())
                : new Listing.Bid(info, draft.price(), draft.price(), null, 0, 0);
    }

    // Internals

    private void commit(Player seller,
                        ListingDraft draft) {
        EconomyProvider provider = economy.get(draft.economyId()).orElse(null);

        if (provider == null) {
            notices.send(seller, Denial.UNAVAILABLE);
            return;
        }

        EconomyService.ChargeResult fee = economy.fee(seller, provider, draft.price());
        Map<String, String> refusal = economy.feeShortfall(seller, provider, fee); // read before the fee is taken

        if (!ItemWithdrawal.has(seller.getInventory(), draft.itemSnapshot(), draft.amount())) {
            notices.send(seller, "errors.item.changed", refusal);
            return;
        }

        Instant now = Instant.now();
        Instant expiresAt = draft.type() == ListingType.AUCTION
                ? auctions.expiresAt(seller, now)
                : now.plusSeconds(draft.bidDurationSeconds());
        Listing listing = assemble(seller, seller.getUniqueId(), draft, provider, now, expiresAt);

        if (!new ListingCreateEvent(seller, listing).callEvent()) {
            return;
        }

        if (!economy.charge(seller, provider, fee)) {
            notices.send(seller, "errors.economy.insufficient-funds-fee", refusal);
            return;
        }

        // stored first, then the item is taken on the seller's thread, and only then does it go up for sale
        Scheduler.runAsync(() -> {
            Listing stored;

            try {
                stored = listings.store(listing);
            } catch (RuntimeException e) {
                refundFee(listing, fee);
                notices.send(seller, "errors.database");
                throw e; // keeps the stack trace in the console
            }

            Runnable rollback = () -> rollback(stored, fee);

            Scheduler.runEntity(seller, () -> {
                if (!ItemWithdrawal.take(seller.getInventory(), draft.itemSnapshot(), draft.amount(), draft.slot())) {
                    rollback.run();
                    notices.send(seller, "errors.item.changed", refusal);
                    return;
                }

                listings.publish(stored);
                new ListingCreatedEvent(seller, stored).callEvent();
                announce(seller, draft, stored, fee);
            }, rollback);
        });
    }

    private void rollback(Listing stored,
                          EconomyService.ChargeResult fee) {
        Scheduler.runAsync(() -> {
            listings.discard(stored);
            refundFee(stored, fee);
        });
    }

    private void refundFee(Listing listing,
                           EconomyService.ChargeResult fee) {
        if (!fee.waived()) {
            players.refund(listing.info().seller(), listing.info().economy(), fee.amount());
        }
    }

    private void announce(Player seller,
                          ListingDraft draft,
                          Listing listing,
                          EconomyService.ChargeResult fee) {
        Listing.Info info = listing.info();
        boolean auction = draft.type() == ListingType.AUCTION;

        Map<String, String> placeholders = ItemDisplay.placeholders(info.item(), info.amount(), configs.lang());
        placeholders.put("seller", seller.getName());
        economy.formatInto(placeholders, "price", info.economy(), draft.price());
        economy.formatInto(placeholders, "fee", info.economy(), fee);

        if (auction) {
            placeholders.put("expires", TimeFormatter.durationOrNever(
                    info.expiresAt(), configs.main().formatting(), configs.lang()));
        } else {
            placeholders.put("duration", TimeFormatter.duration(
                    Duration.ofSeconds(draft.bidDurationSeconds()), configs.main().formatting(), configs.lang()));
        }

        validator.markListed(seller.getUniqueId());

        String lang = auction ? "auctions.sell" : "bids.create";
        boolean toSeller = auction
                ? configs.main().auctions().flow().announceToSeller()
                : configs.main().bids().flow().announceToSeller();
        Predicate<Player> audience = toSeller
                ? Messenger.EVERYONE
                : player -> !player.getUniqueId().equals(seller.getUniqueId());

        notices.send(seller, lang + ".success", placeholders);
        notices.broadcast(lang + ".broadcast", placeholders, audience);
        discord.post(auction ? DiscordService.Event.AUCTION_NEW : DiscordService.Event.BID_NEW, info, placeholders);
    }
}