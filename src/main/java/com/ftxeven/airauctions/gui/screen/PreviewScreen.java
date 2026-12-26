package com.ftxeven.airauctions.gui.screen;

import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.action.AmountAction;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.listing.workflow.BidService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

// A closer look at one listing, live or from history: its shulker contents, or its list of bids
public final class PreviewScreen extends ListingScreen {

    private final boolean bidList;

    public PreviewScreen(ListingGuiManager guis, boolean bidList) {
        super(guis);
        this.bidList = bidList;
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        if (session.attribute(SessionKeys.LISTING_ID, String.class) != null) {
            resolveTargetListing(viewer, session);
        } else {
            prepareHistory(viewer, session);
        }

        if (bidList) {
            prepareBids(viewer, session);
        }
    }

    @Override
    public void render(Player viewer, GuiSession session) {
        super.render(viewer, session);
        draw(viewer, session, entries(viewer, session, BIDDER_LIST), layout(session).bidderSlots());
    }

    @Override
    public List<RenderEntry> entries(Player viewer, GuiSession session, String name) {
        return bidList && name.equals(BIDDER_LIST)
                ? bidderEntries(session)
                : super.entries(viewer, session, name);
    }

    @Override
    protected @Nullable Featured featured(Player viewer, GuiSession session) {
        Listing listing = targetListing(session);

        if (listing != null) {
            ListingScope scope = targetScope(session);

            return new Featured(
                    template(listingRender(session, scope), null),
                    listing.displayItem(),
                    guis.placeholders().forListing(listing),
                    guis.flags().forListing(viewer, scope, listing));
        }

        HistoryEntry history = history(session);

        return history == null ? null : new Featured(
                template(layout(session).listing(), historyVariant(history, owner(viewer, session))),
                history.displayItem(),
                guis.placeholders().forHistory(history),
                guis.flags().forHistory(viewer, history));
    }

    private void prepareHistory(Player viewer, GuiSession session) {
        String id = session.attribute(SessionKeys.HISTORY_ID, String.class);
        Long completedAt = session.attribute(SessionKeys.HISTORY_COMPLETED_AT, Long.class);

        HistoryEntry entry = id != null && completedAt != null
                ? services.history().find(id, Instant.ofEpochMilli(completedAt)).orElse(null)
                : null;

        session.attribute(SessionKeys.HISTORY_ENTRY, entry);
        session.flagResolver(guis.flags().forHistory(viewer, entry));

        if (entry != null) {
            session.placeholders().putAll(guis.placeholders().forHistory(entry));
        }
    }

    private @Nullable HistoryEntry history(GuiSession session) {
        return session.attribute(SessionKeys.HISTORY_ENTRY, HistoryEntry.class);
    }

    // Bids

    private void prepareBids(Player viewer, GuiSession session) {
        Listing.Bid bid = targetListing(session) instanceof Listing.Bid live ? live : null;

        if (bid != null) {
            BidService.NextOffer next = services.bids().nextOfferBounds(bid);

            services.economy().formatInto(session.placeholders(), "offer", bid.info().economy(), next.min());
            guis.placeholders().putYourOffer(session.placeholders(), bid, viewer.getUniqueId());
        }

        session.attribute(SessionKeys.AMOUNT_EDITOR, AmountAction.Editor.directBid(guis, () -> bid));

        int pageSize = pageSize(session, BIDDER_LIST, layout(session).bidderSlots());
        PageResult<BidEntry> result = queryClamped(session, page -> bids(session, page, pageSize));

        session.totalPages(result.totalPages());
    }

    private PageResult<BidEntry> bids(GuiSession session, int page, int pageSize) {
        Listing listing = targetListing(session);

        if (listing != null) {
            return services.bids().bidEntries(listing.info().id(), page, pageSize);
        }

        return history(session) instanceof HistoryEntry.Bid settled
                ? services.history().bidEntries(settled, page, pageSize)
                : PageResult.empty(page);
    }

    private List<RenderEntry> bidderEntries(GuiSession session) {
        Tiered template = layout(session).bidder();
        PageResult<?> result = session.attribute(SessionKeys.PAGE_RESULT, PageResult.class);
        String economy = economy(session);

        if (template == null || result == null || economy == null) {
            return List.of();
        }

        int position = (session.page() - 1) * pageSize(session, BIDDER_LIST, layout(session).bidderSlots()) + 1;
        List<RenderEntry> entries = new ArrayList<>(result.items().size());

        for (Object item : result.items()) {
            if (item instanceof BidEntry entry) {
                entries.add(new RenderEntry(
                        template,
                        null,
                        guis.placeholders().forBidEntry(economy, entry, position++),
                        session.flagResolver(),
                        entry.bidder().toString(),
                        null));
            }
        }

        return entries;
    }

    private @Nullable String economy(GuiSession session) {
        Listing listing = targetListing(session);

        if (listing != null) {
            return listing.info().economy();
        }

        HistoryEntry history = history(session);
        return history != null ? history.info().economy() : null;
    }
}