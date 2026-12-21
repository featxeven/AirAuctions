package com.ftxeven.airauctions.gui.render;

import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingType;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.ListingValidator;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.IntSupplier;

// The '=has:', '=is:' and '=can:' flags used in lore and actions.
public final class ListingFlags {

    private final ListingGuiManager guis;
    private final ServiceManager services;

    public ListingFlags(ListingGuiManager guis) {
        this.guis = guis;
        this.services = guis.services();
    }

    public Function<String, String> forListing(Player viewer,
                                               @Nullable ListingScope scope,
                                               @Nullable Listing listing) {
        return flags(viewer, (namespace, value) -> switch (namespace) {
            case "is" -> is(viewer, scope, listing, value);
            case "can" -> listing != null && can(viewer, scope, listing, value);
            default -> false;
        });
    }

    public Function<String, String> forHistory(Player viewer, @Nullable HistoryEntry entry) {
        return flags(viewer, (namespace, value) -> namespace.equals("is")
                && entry != null
                && typeOrShulker(entry.info().item(), entry.type(), value));
    }

    public Function<String, String> forDraft(Player seller, CreationDraft draft) {
        return flags(seller, (namespace, value) -> switch (namespace) {
            case "is" -> value.equals("fee") && fee(seller, draft).applies();
            case "can" -> value.equals("list") && canList(seller, draft);
            default -> false;
        });
    }

    public Function<String, String> forBulkReclaim(Player viewer,
                                                   ReclaimService.ReclaimKind kind,
                                                   ListingQuery query) {
        ReclaimService.ReclaimAvailability availability = services.reclaims().availability(kind, viewer, query);

        return flags(viewer, (namespace, value) -> switch (namespace) {
            case "is" -> value.equals("valid") && availability.anyValid();
            case "can" -> value.equals(kind.flagName()) && availability.anyReclaimable();
            default -> false;
        });
    }

    public Function<String, String> forBuyAmount(Player viewer,
                                                 Listing.@Nullable Auction auction,
                                                 IntSupplier amount) {
        return flags(viewer, (namespace, value) -> switch (namespace) {
            case "is" -> is(viewer, ListingScope.ACTIVE, auction, value);
            case "can" -> auction != null
                    && value.equals("buy")
                    && services.auctions().eligibleToPurchase(viewer, auction, amount.getAsInt()).ok();
            default -> false;
        });
    }

    public Function<String, String> forPlaceBid(Player viewer,
                                                Listing.@Nullable Bid bid,
                                                DoubleSupplier offer) {
        return flags(viewer, (namespace, value) -> switch (namespace) {
            case "is" -> is(viewer, ListingScope.ACTIVE, bid, value);
            case "can" -> bid != null
                    && value.equals("bid")
                    && services.bids().eligibleToBid(viewer, bid, offer.getAsDouble()).ok();
            default -> false;
        });
    }

    // Each flag is worked out once. 'has:' means the same everywhere, the rest is up to 'rules'.
    private static Function<String, String> flags(Player viewer, BiPredicate<String, String> rules) {
        Map<String, String> cache = new HashMap<>();

        return key -> cache.computeIfAbsent(key, k -> {
            int separator = k.indexOf(':');

            if (separator < 0) {
                return "false";
            }

            String namespace = k.substring(0, separator);
            String value = k.substring(separator + 1);

            return String.valueOf(namespace.equals("has")
                    ? viewer.hasPermission(value)
                    : rules.test(namespace, value));
        });
    }

    private boolean is(Player viewer,
                       @Nullable ListingScope scope,
                       @Nullable Listing listing,
                       String value) {
        if (listing == null) {
            return false;
        }

        return switch (value) {
            case "valid" -> scope != null && services.listings().belongsToScope(listing, scope);
            case "owned" -> scope != null && owns(viewer, scope, listing);
            default -> typeOrShulker(listing.info().item(), listing.type(), value);
        };
    }

    private static boolean typeOrShulker(ItemStack item, ListingType type, String value) {
        return switch (value) {
            case "shulker" -> Tag.SHULKER_BOXES.isTagged(item.getType());
            case "bid" -> type == ListingType.BID;
            case "auction" -> type == ListingType.AUCTION;
            default -> false;
        };
    }

    private static boolean owns(Player viewer, ListingScope scope, Listing listing) {
        return switch (scope.ownerRole()) {
            case SELLER -> listing.info().seller().equals(viewer.getUniqueId());
            case CURRENT_BIDDER -> listing instanceof Listing.Bid bid
                    && viewer.getUniqueId().equals(bid.currentBidder());
        };
    }

    private boolean can(Player viewer,
                        @Nullable ListingScope scope,
                        Listing listing,
                        String value) {
        return switch (value) {
            case "buy" -> listing instanceof Listing.Auction auction && mayBuy(viewer, auction);
            case "bid" -> listing instanceof Listing.Bid bid && services.bids().eligibleToBid(viewer, bid).ok();
            case "cancel" -> services.listings().eligibleToCancel(viewer, listing).ok();
            case "claim" -> scope == ListingScope.EXPIRED
                    && services.reclaims().eligibleToReclaim(ReclaimService.ReclaimKind.CLAIM, viewer, listing).ok();
            case "collect" -> scope == ListingScope.STORAGE
                    && services.reclaims().eligibleToReclaim(ReclaimService.ReclaimKind.COLLECT, viewer, listing).ok();
            default -> false;
        };
    }

    private boolean mayBuy(Player viewer, Listing.Auction auction) {
        boolean amountFlow = guis.isEnabled(GuiIds.BUY_AMOUNT) && services.auctions().usesAmountSelection(auction);

        return (amountFlow
                ? services.auctions().eligibleToOpenBuyAmount(viewer, auction)
                : services.auctions().eligibleToPurchase(viewer, auction)).ok();
    }

    private EconomyService.ChargeResult fee(Player seller, CreationDraft draft) {
        return services.economy().fee(seller, draft.provider(), draft.price());
    }

    private boolean canList(Player seller, CreationDraft draft) {
        ListingValidator validator = services.validator();
        EconomyService economy = services.economy();
        UUID uuid = seller.getUniqueId();

        return validator.validate(seller, draft.item(), draft.amount()).ok()
                && validator.validateListingLimit(uuid, validator.maxActiveListings(uuid)).ok()
                && validator.validateExpiredLimit(uuid, guis.configs().main().listings().maxExpired()).ok()
                && (draft.bidDurationSeconds() == null
                || services.bids().validateDuration(seller, draft.bidDurationSeconds()).ok())
                && economy.eligibleForPrice(draft.price(), draft.provider()).ok()
                && economy.eligibleForFee(seller, draft.provider(), fee(seller, draft)).ok();
    }

    // A listing not yet created, as previewed before the seller confirms. 'bidDurationSeconds' is null for an auction.
    public record CreationDraft(ItemStack item,
                                int amount,
                                double price,
                                EconomyProvider provider,
                                @Nullable Integer bidDurationSeconds
    ) {
    }
}