package com.ftxeven.airauctions.gui.action;

import com.ftxeven.airauctions.core.gui.action.Action;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.core.gui.action.PromptAction;
import com.ftxeven.airauctions.core.gui.nav.Navigation;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.ListingDraft;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingType;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.Eligibility;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.ValidationResult;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

public final class ListingActions {

    private final ListingGuiManager guis;
    private final ServiceManager services;
    private final Notices notices;

    private ListingActions(ListingGuiManager guis) {
        this.guis = guis;
        this.services = guis.services();
        this.notices = new Notices(guis.configs());
    }

    public static void register(ListingGuiManager guis) {
        new ListingActions(guis).registerAll(guis.guis().actions());
    }

    private void registerAll(Actions actions) {
        ConfirmGates gates = new ConfirmGates(guis, notices);

        actions.register("filter", CyclerActions.filter(guis))
                .register("sort", CyclerActions.sort(guis))
                .register("amount", new AmountAction(notices))
                .register("search", search())
                .register("view_bid", preview(GuiIds.VIEW_BID,
                        listing -> listing instanceof Listing.Bid,
                        entry -> entry.type() == ListingType.BID))
                .register("view_shulker", preview(GuiIds.VIEW_SHULKER,
                        listing -> isShulker(listing.info().item()),
                        entry -> isShulker(entry.info().item())))
                .register("list", this::list)
                .register("place_bid", onListing(this::placeBid))
                .register("bid", onListing(this::bid));

        actions.registerConfirmable("buy", onListing(this::buy), gates.buy())
                .registerConfirmable("cancel", onListing(this::cancel), gates.single(GuiIds.CANCEL,
                        (viewer, listing) -> services.listings().eligibleToCancel(viewer, listing)))
                .registerConfirmable("delete", onListing(this::delete), gates.single(GuiIds.DELETE,
                        (viewer, listing) -> eligibleToDelete(viewer)));

        reclaim(actions, gates, "claim", ReclaimService.ReclaimKind.CLAIM);
        reclaim(actions, gates, "collect", ReclaimService.ReclaimKind.COLLECT);
    }

    private void reclaim(Actions actions,
                         ConfirmGates gates,
                         String key,
                         ReclaimService.ReclaimKind kind) {
        actions.registerConfirmable(
                key,
                onListing((context, listing) ->
                        notices.report(context, services.reclaims().reclaim(kind, context.viewer(), listing))),
                gates.single(kind.confirmGuiId(),
                        (viewer, listing) -> services.reclaims().eligibleToReclaim(kind, viewer, listing)));

        actions.registerConfirmable(key + "_all", reclaimAll(kind), gates.bulk(kind));
    }

    // Shared

    static Optional<Listing> find(ServiceManager services, ActionContext context) {
        String id = context.placeholders().get("id");
        return id != null ? services.listings().find(id) : Optional.empty();
    }

    // Forward to 'guiId'. It starts on page 1 and shows the same player's data unless 'args' (the navigation
    // params '[open]' takes) say otherwise.
    static void open(ActionContext context,
                     String guiId,
                     String args,
                     Map<String, Object> attributes) {
        Navigation.Params params = Navigation.parse("page:1 target:current " + args, context);

        Navigation.plan(context, params, guiId, context.guiId(), params.replace())
                .open(context, attributes);
    }

    public static Eligibility eligibleToDelete(Player admin) {
        return admin.hasPermission(Permissions.command("delete"))
                ? Eligibility.eligible()
                : Eligibility.denied("errors.item.unavailable");
    }

    private Action onListing(BiConsumer<ActionContext, Listing> handler) {
        return (context, args) -> find(services, context).ifPresentOrElse(
                listing -> handler.accept(context, listing),
                () -> notices.unavailable(context));
    }

    private static boolean isShulker(ItemStack item) {
        return Tag.SHULKER_BOXES.isTagged(item.getType());
    }

    // Listing actions

    private void buy(ActionContext context, Listing listing) {
        if (!(listing instanceof Listing.Auction auction)) {
            return;
        }

        Integer selected = context.session().attribute(SessionKeys.BUY_AMOUNT, Integer.class);
        int amount = selected != null
                ? Math.min(selected, auction.remainingAmount())
                : auction.remainingAmount();

        notices.report(context, services.auctions().purchase(context.viewer(), auction, amount));
    }

    private void bid(ActionContext context, Listing listing) {
        if (!(listing instanceof Listing.Bid bid)) {
            return;
        }

        Double selected = context.session().attribute(SessionKeys.BID_OFFER, Double.class);
        double offer = selected != null ? selected : services.bids().nextOfferBounds(bid).min();

        notices.report(context, services.bids().placeBid(context.viewer(), bid, offer));
    }

    private void placeBid(ActionContext context, Listing listing) {
        if (!(listing instanceof Listing.Bid bid) || services.listings().resolveScope(listing).isEmpty()) {
            notices.unavailable(context);
            return;
        }

        if (notices.denied(context, services.bids().eligibleToBid(context.viewer(), bid))) {
            return;
        }

        if (guis.isEnabled(GuiIds.PLACE_BID)) {
            open(context, GuiIds.PLACE_BID, "", Map.of(SessionKeys.LISTING_ID, listing.info().id()));
        } else {
            AmountAction.ask(context, AmountAction.Editor.directBid(guis, () -> bid));
        }
    }

    private void cancel(ActionContext context, Listing listing) {
        notices.report(context, services.listings().cancel(context.viewer(), listing));
    }

    private void delete(ActionContext context, Listing listing) {
        Player admin = context.viewer();

        if (notices.denied(context, eligibleToDelete(admin))) {
            return;
        }

        switch (listing) {
            case Listing.Auction auction -> services.auctions().delete(auction, admin);
            case Listing.Bid bid -> services.bids().delete(bid, admin);
        }
    }

    private Action reclaimAll(ReclaimService.ReclaimKind kind) {
        return (context, args) -> {
            ListingQuery query = context.session().attribute(SessionKeys.RECLAIM_QUERY, ListingQuery.class);

            services.reclaims().reclaimAll(kind, context.viewer(), query != null
                    ? query
                    : ListingOptions.reclaimQuery(context.viewer().getUniqueId(), kind, null));
        };
    }

    // [search] <navigation params, query:<answer>>
    private Action search() {
        return new PromptAction("search", GuiIds.SEARCH, "query", answer -> {
            String query = services.search().normalize(answer);
            return query != null ? Map.of(SessionKeys.SEARCH_QUERY, query) : Map.of();
        });
    }

    // [view_bid] and [view_shulker]

    private Action preview(String guiId,
                           Predicate<Listing> listings,
                           Predicate<HistoryEntry> records) {
        return (context, args) -> previewed(context, listings, records).ifPresentOrElse(
                attributes -> open(context, guiId, args, attributes),
                () -> notices.unavailable(context));
    }

    // The listing the clicked entry stands for, or its history record.
    private Optional<Map<String, Object>> previewed(ActionContext context,
                                                    Predicate<Listing> listings,
                                                    Predicate<HistoryEntry> records) {
        String id = context.placeholders().get("id");
        String completedAt = context.placeholders().get("completed_at");

        if (id == null) {
            return Optional.empty();
        }

        if (completedAt == null) {
            return services.listings().find(id)
                    .filter(listings)
                    .map(listing -> Map.<String, Object>of(SessionKeys.LISTING_ID, id));
        }

        long millis;

        try {
            millis = Long.parseLong(completedAt);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }

        return services.history().find(id, Instant.ofEpochMilli(millis))
                .filter(records)
                .map(entry -> Map.<String, Object>of(
                        SessionKeys.HISTORY_ID, id,
                        SessionKeys.HISTORY_COMPLETED_AT, millis));
    }

    // [list]

    private void list(ActionContext context, String args) {
        Player seller = context.viewer();
        ListingDraft draft = context.session().attribute(SessionKeys.DRAFT, ListingDraft.class);

        if (draft == null) {
            context.logger().warning("[list] action used on item '" + context.itemKey() + "' in GUI '"
                    + context.guiId() + "' but no listing draft is present on the session");
            return;
        }

        EconomyService economy = services.economy();
        EconomyProvider provider = economy.get(draft.economyId()).orElse(null);

        if (provider == null) {
            notices.unavailable(context);
            return;
        }

        ValidationResult structural = services.validator().validate(seller, draft.itemSnapshot(), draft.amount());

        if (!structural.ok()) {
            structural.send(seller, guis.configs(), context.messenger());
            return;
        }

        if (notices.denied(context, economy.eligibleForPrice(draft.price(), provider))) {
            return;
        }

        EconomyService.ChargeResult fee = economy.fee(seller, provider, draft.price());

        if (notices.denied(context, economy.eligibleForFee(seller, provider, fee))) {
            return;
        }

        services.validator().checkListingLimits(
                seller,
                context.messenger(),
                () -> create(context, seller, draft, provider, fee));
    }

    private void create(ActionContext context,
                        Player seller,
                        ListingDraft draft,
                        EconomyProvider provider,
                        EconomyService.ChargeResult fee) {
        services.listings().finalizeCreation(
                seller,
                draft.itemSnapshot(),
                draft.amount(),
                draft.slot(),
                provider,
                fee,
                context.placeholders(),
                item -> draft.type() == ListingType.AUCTION
                        ? services.auctions().prepare(seller, item, draft.amount(), draft.price(), provider)
                        : services.bids().prepare(
                        seller,
                        item,
                        draft.amount(),
                        draft.price(),
                        draft.bidDurationSeconds(),
                        provider
                ),
                prepared -> {
                    services.validator().markListed(seller.getUniqueId());

                    if (draft.type() == ListingType.AUCTION) {
                        services.auctions().announceCreated(seller, prepared);
                    } else {
                        services.bids().announceCreated(seller, prepared);
                    }
                }
        );
    }
}