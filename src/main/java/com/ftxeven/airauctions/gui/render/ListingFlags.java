package com.ftxeven.airauctions.gui.render;

import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingType;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.service.listing.ListingValidator;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.IntSupplier;

// The '=has:', '=is:' and '=can:' flags used in lore and actions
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

    public Function<String, String> forDraft(Player seller, ListingDraft draft) {
        return flags(seller, (namespace, value) -> switch (namespace) {
            case "is" -> value.equals("fee") && chargesFee(seller, draft);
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
                    && services.auctions().checkPurchase(viewer, auction, amount.getAsInt()).ok();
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
                    && services.bids().checkBid(viewer, bid, offer.getAsDouble()).ok();
            default -> false;
        });
    }

    // Each flag is worked out once. 'has:' means the same everywhere, the rest is up to 'rules'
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
            case "bid" -> listing instanceof Listing.Bid bid && services.bids().checkBid(viewer, bid).ok();
            case "cancel" -> services.listings().checkCancel(viewer, listing).ok();
            case "claim" -> scope == ListingScope.EXPIRED
                    && services.reclaims().checkReclaim(ReclaimService.ReclaimKind.CLAIM, viewer, listing).ok();
            case "collect" -> scope == ListingScope.STORAGE
                    && services.reclaims().checkReclaim(ReclaimService.ReclaimKind.COLLECT, viewer, listing).ok();
            default -> false;
        };
    }

    private boolean mayBuy(Player viewer, Listing.Auction auction) {
        boolean amountFlow = guis.isEnabled(GuiIds.BUY_AMOUNT) && services.auctions().usesAmountSelection(auction);

        return (amountFlow
                ? services.auctions().checkBuyAmount(viewer, auction)
                : services.auctions().checkPurchase(viewer, auction)).ok();
    }

    private boolean chargesFee(Player seller, ListingDraft draft) {
        return services.economy().get(draft.economyId())
                .map(provider -> services.economy().fee(seller, provider, draft.price()).applies())
                .orElse(false);
    }

    private boolean canList(Player seller, ListingDraft draft) {
        ListingValidator validator = services.validator();

        return validator.checkList(seller, draft)
                .then(() -> validator.checkLimits(seller.getUniqueId()))
                .ok();
    }
}