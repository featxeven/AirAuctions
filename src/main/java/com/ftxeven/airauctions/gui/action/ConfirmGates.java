package com.ftxeven.airauctions.gui.action;

import com.ftxeven.airauctions.core.gui.action.Action;
import com.ftxeven.airauctions.core.gui.action.ActionArgs;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.service.Eligibility;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import org.bukkit.Tag;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

// '[confirm:key]': checks the click may go ahead, then opens the screen that asks the player to confirm it
final class ConfirmGates {

    private record Request(String guiId,
                           Eligibility eligibility,
                           Map<String, Object> attributes) {
    }

    private final ListingGuiManager guis;
    private final Notices notices;

    ConfirmGates(ListingGuiManager guis, Notices notices) {
        this.guis = guis;
        this.notices = notices;
    }

    // cancel, delete, claim, collect
    Action single(String guiId, BiFunction<Player, Listing, Eligibility> check) {
        return gate((context, args) -> found(context).map(listing -> request(context, guiId, check, listing)));
    }

    // buy, which has three screens to choose from
    Action buy() {
        return gate((context, args) -> found(context).map(listing -> {
            String guiId = buyScreen(listing);

            return request(context, guiId, (viewer, target) -> eligibleToBuy(viewer, target, guiId), listing);
        }));
    }

    // claim_all, collect_all
    Action bulk(ReclaimService.ReclaimKind kind) {
        return gate((context, args) -> {
            boolean filtered = Boolean.parseBoolean(ActionArgs.parse(args).getOrDefault("filtered", "false"));
            String search = filtered
                    ? context.session().attribute(SessionKeys.SEARCH_QUERY, String.class)
                    : null;

            ListingQuery query = ListingOptions.reclaimQuery(context.viewer().getUniqueId(), kind, search);
            Eligibility eligibility = guis.services().reclaims()
                    .availability(kind, context.viewer(), query)
                    .toEligibility(kind);

            return Optional.of(new Request(
                    kind.confirmAllGuiId(),
                    eligibility,
                    Map.of(SessionKeys.RECLAIM_QUERY, query, SessionKeys.RECLAIM_KIND, kind)));
        });
    }

    private Action gate(BiFunction<ActionContext, String, Optional<Request>> resolver) {
        return (context, args) -> {
            Request request = resolver.apply(context, args).orElse(null);

            if (request == null) {
                notices.unavailable(context);
            } else if (!notices.denied(context, request.eligibility())) {
                ListingActions.open(context, request.guiId(), "", request.attributes());
            }
        };
    }

    private Optional<Listing> found(ActionContext context) {
        return ListingActions.find(guis.services(), context)
                .filter(listing -> guis.services().listings().resolveScope(listing).isPresent());
    }

    private static Request request(ActionContext context,
                                   String guiId,
                                   BiFunction<Player, Listing, Eligibility> check,
                                   Listing listing) {
        return new Request(
                guiId,
                check.apply(context.viewer(), listing),
                Map.of(SessionKeys.LISTING_ID, listing.info().id()));
    }

    private Eligibility eligibleToBuy(Player viewer, Listing listing, String guiId) {
        if (!(listing instanceof Listing.Auction auction)) {
            return Eligibility.denied("errors.item.unavailable");
        }

        return guiId.equals(GuiIds.BUY_AMOUNT)
                ? guis.services().auctions().eligibleToOpenBuyAmount(viewer, auction)
                : guis.services().auctions().eligibleToPurchase(viewer, auction);
    }

    private String buyScreen(Listing listing) {
        if (Tag.SHULKER_BOXES.isTagged(listing.info().item().getType()) && guis.isEnabled(GuiIds.BUY_SHULKER)) {
            return GuiIds.BUY_SHULKER;
        }

        if (listing.deliverableAmount() >= guis.configs().expansions().economy().buyAmountTrigger()
                && guis.isEnabled(GuiIds.BUY_AMOUNT)) {
            return GuiIds.BUY_AMOUNT;
        }

        return GuiIds.BUY;
    }
}