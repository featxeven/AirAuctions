package com.ftxeven.airauctions.gui.action;

import com.ftxeven.airauctions.core.action.ActionArgs;
import com.ftxeven.airauctions.core.action.ActionHandler;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.core.gui.action.PromptAction;
import com.ftxeven.airauctions.core.gui.nav.Navigation;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.action.ConfirmGates.Check;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.model.ListingType;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Notices;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import org.bukkit.Tag;
import org.bukkit.inventory.ItemStack;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Predicate;

// the '[key]' actions about listings, and what each checks before asking to be confirmed
public final class ListingActions {

    private final ListingGuiManager guis;
    private final ServiceManager services;
    private final Notices notices;

    private ListingActions(ListingGuiManager guis) {
        this.guis = guis;
        this.services = guis.services();
        this.notices = services.notices();
    }

    public static void register(ListingGuiManager guis) {
        new ListingActions(guis).registerAll(guis.guis().actions());
    }

    private void registerAll(Actions actions) {
        ConfirmGates gates = new ConfirmGates(notices);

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

        gates.register(actions, "buy", onListing(this::buy), listingGate(this::checkBuy));
        gates.register(actions, "cancel", onListing(this::cancel), listingGate((context, listing) ->
                confirm(GuiIds.CANCEL, listing, services.listings().checkCancel(context.viewer(), listing))));
        gates.register(actions, "delete", onListing(this::delete), listingGate((context, listing) ->
                confirm(GuiIds.DELETE, listing, services.listings().checkDelete(context.viewer()))));

        registerReclaim(actions, gates, ReclaimService.ReclaimKind.CLAIM);
        registerReclaim(actions, gates, ReclaimService.ReclaimKind.COLLECT);
    }

    // claim and claim_all, or collect and collect_all
    private void registerReclaim(Actions actions,
                                 ConfirmGates gates,
                                 ReclaimService.ReclaimKind kind) {
        String key = kind.flagName();

        gates.register(actions, key,
                onListing((context, listing) ->
                        report(context, services.reclaims().reclaim(kind, context.viewer(), listing))),
                listingGate((context, listing) -> confirm(GuiIds.confirm(kind), listing,
                        services.reclaims().checkReclaim(kind, context.viewer(), listing))));

        gates.register(actions, key + "_all",
                reclaimAll(kind),
                (context, args) -> checkReclaimAll(context, args, kind));
    }

    // Checks

    // a gate about the clicked listing, which has to still be available
    private ConfirmGates.Gate listingGate(BiFunction<ActionContext, Listing, Check> check) {
        return (context, args) -> find(context)
                .filter(listing -> services.listings().resolveScope(listing).isPresent())
                .map(listing -> check.apply(context, listing))
                .orElseGet(() -> Check.deny(Denial.UNAVAILABLE));
    }

    private static Check confirm(String guiId,
                                 Listing listing,
                                 Outcome<Void> check) {
        return check instanceof Outcome.Denied<Void> denied
                ? Check.deny(denied.denial())
                : Check.ask(guiId, Map.of(SessionKeys.LISTING_ID, listing.info().id()));
    }

    // buying has three screens to choose from
    private Check checkBuy(ActionContext context, Listing listing) {
        if (!(listing instanceof Listing.Auction auction)) {
            return Check.deny(Denial.UNAVAILABLE);
        }

        if (isShulker(auction.info().item()) && guis.isEnabled(GuiIds.BUY_SHULKER)) {
            return confirm(GuiIds.BUY_SHULKER, auction,
                    services.auctions().checkPurchase(context.viewer(), auction));
        }

        if (services.auctions().usesAmountSelection(auction) && guis.isEnabled(GuiIds.BUY_AMOUNT)) {
            return confirm(GuiIds.BUY_AMOUNT, auction,
                    services.auctions().checkBuyAmount(context.viewer(), auction));
        }

        return confirm(GuiIds.BUY, auction, services.auctions().checkPurchase(context.viewer(), auction));
    }

    private Check checkReclaimAll(ActionContext context,
                                  String args,
                                  ReclaimService.ReclaimKind kind) {
        boolean filtered = Boolean.parseBoolean(ActionArgs.parse(args).getOrDefault("filtered", "false"));
        String search = filtered
                ? context.session().attribute(SessionKeys.SEARCH_QUERY, String.class)
                : null;
        ListingQuery query = ListingOptions.reclaimQuery(context.viewer().getUniqueId(), kind, search);
        Outcome<Void> check = services.reclaims().availability(kind, context.viewer(), query).outcome(kind);

        return check instanceof Outcome.Denied<Void> denied
                ? Check.deny(denied.denial())
                : Check.ask(GuiIds.confirmAll(kind),
                Map.of(SessionKeys.RECLAIM_QUERY, query, SessionKeys.RECLAIM_KIND, kind));
    }

    // Actions

    private void buy(ActionContext context, Listing listing) {
        if (!(listing instanceof Listing.Auction auction)) {
            return;
        }

        Integer selected = context.session().attribute(SessionKeys.BUY_AMOUNT, Integer.class);
        int amount = selected != null
                ? Math.min(selected, auction.remainingAmount())
                : auction.remainingAmount();

        report(context, services.auctions().purchase(context.viewer(), auction, amount));
    }

    private void bid(ActionContext context, Listing listing) {
        if (!(listing instanceof Listing.Bid bid)) {
            return;
        }

        Double selected = context.session().attribute(SessionKeys.BID_OFFER, Double.class);
        double offer = selected != null ? selected : services.bids().nextOfferBounds(bid).min();

        report(context, services.bids().placeBid(context.viewer(), bid, offer));
    }

    private void placeBid(ActionContext context, Listing listing) {
        if (!(listing instanceof Listing.Bid bid) || services.listings().resolveScope(listing).isEmpty()) {
            unavailable(context);
            return;
        }

        if (report(context, services.bids().checkBid(context.viewer(), bid))) {
            return;
        }

        if (guis.isEnabled(GuiIds.PLACE_BID)) {
            open(context, GuiIds.PLACE_BID, "", Map.of(SessionKeys.LISTING_ID, listing.info().id()));
        } else {
            AmountAction.ask(context, AmountAction.Editor.directBid(guis, () -> bid));
        }
    }

    private void cancel(ActionContext context, Listing listing) {
        report(context, services.listings().cancel(context.viewer(), listing));
    }

    private void delete(ActionContext context, Listing listing) {
        if (!report(context, services.listings().checkDelete(context.viewer()))) {
            services.listings().delete(listing, context.viewer());
        }
    }

    private ActionHandler<ActionContext> reclaimAll(ReclaimService.ReclaimKind kind) {
        return (context, args) -> {
            ListingQuery query = context.session().attribute(SessionKeys.RECLAIM_QUERY, ListingQuery.class);

            services.reclaims().reclaimAll(kind, context.viewer(), query != null
                    ? query
                    : ListingOptions.reclaimQuery(context.viewer().getUniqueId(), kind, null));
        };
    }

    // [list]
    private void list(ActionContext context, String args) {
        ListingDraft draft = context.session().attribute(SessionKeys.DRAFT, ListingDraft.class);

        if (draft == null) {
            context.logger().warning("[list] action used on item '" + context.itemKey() + "' in GUI '"
                    + context.guiId() + "' but no listing draft is present on the session");
            return;
        }

        services.creation().create(context.viewer(), draft, context.display());
    }

    // [search] <navigation params, query:<answer>>
    private ActionHandler<ActionContext> search() {
        return new PromptAction("search", GuiIds.SEARCH, "query",
                (context, answer) -> switch (services.validator().checkSearch(answer)) {
                    case Outcome.Ok<String>(String query) -> Optional.of(query != null
                            ? Map.<String, Object>of(SessionKeys.SEARCH_QUERY, query)
                            : Map.<String, Object>of());
                    case Outcome.Denied<String> denied -> {
                        report(context, denied);
                        yield Optional.empty();
                    }
                });
    }

    // [view_bid] and [view_shulker]
    private ActionHandler<ActionContext> preview(String guiId,
                                                 Predicate<Listing> listings,
                                                 Predicate<HistoryEntry> records) {
        return (context, args) -> previewed(context, listings, records).ifPresentOrElse(
                attributes -> open(context, guiId, args, attributes),
                () -> unavailable(context));
    }

    // the listing the clicked entry stands for, or its history record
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

    // Shared

    // Forward to 'guiId'. It starts on page 1 and shows the same player's data unless 'args' (the navigation
    // params '[open]' takes) say otherwise
    static void open(ActionContext context,
                     String guiId,
                     String args,
                     Map<String, Object> attributes) {
        Navigation.Params params = Navigation.parse("page:1 target:current " + args, context, null);

        Navigation.plan(context, params, guiId, context.guiId(), params.replace())
                .open(context, attributes);
    }

    private Optional<Listing> find(ActionContext context) {
        String id = context.placeholders().get("id");
        return id != null ? services.listings().find(id) : Optional.empty();
    }

    private ActionHandler<ActionContext> onListing(BiConsumer<ActionContext, Listing> handler) {
        return (context, args) -> find(context).ifPresentOrElse(
                listing -> handler.accept(context, listing),
                () -> unavailable(context));
    }

    private boolean report(ActionContext context, Outcome<?> outcome) {
        return notices.report(context.viewer(), outcome, context.display());
    }

    private void unavailable(ActionContext context) {
        notices.send(context.viewer(), Denial.UNAVAILABLE, context.display());
    }

    private static boolean isShulker(ItemStack item) {
        return Tag.SHULKER_BOXES.isTagged(item.getType());
    }
}