package com.ftxeven.airauctions.gui.screen;

import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

public final class ConfirmScreen extends ListingScreen {

    public ConfirmScreen(ListingGuiManager guis) {
        super(guis);
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        ReclaimService.ReclaimKind kind =
                session.attribute(SessionKeys.RECLAIM_KIND, ReclaimService.ReclaimKind.class);

        if (kind == null) {
            resolveTargetListing(viewer, session);
            return;
        }

        ListingQuery query = session.attribute(SessionKeys.RECLAIM_QUERY, ListingQuery.class);

        session.flagResolver(guis.flags().forBulkReclaim(viewer, kind, query != null
                ? query
                : ListingOptions.reclaimQuery(viewer.getUniqueId(), kind, null)));
    }

    @Override
    protected @Nullable Featured featured(Player viewer, GuiSession session) {
        Listing listing = targetListing(session);
        ListingScope scope = targetScope(session);

        if (listing == null || scope == null) {
            return null;
        }

        return new Featured(
                template(listingRender(session, scope), null),
                listing.displayItem(),
                guis.placeholders().forListing(listing),
                guis.flags().forListing(viewer, scope, listing));
    }
}