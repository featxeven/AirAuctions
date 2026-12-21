package com.ftxeven.airauctions.gui;

import com.ftxeven.airauctions.core.gui.GuiSession;

import java.util.Locale;

// Every value this plugin keeps on a GuiSession. 'filter-*', 'sort-*' and 'search-query' are also written by
// navigation params ('filter:<dim>:<value>') and commands
public final class SessionKeys {

    public static final String SEARCH_QUERY = "search-query";
    public static final String SORT_DIMENSION = "sort-dimension";

    // What a screen shows: kept when going back to it
    public static final String LISTING_ID = GuiSession.ARGUMENT_PREFIX + "target-listing-id";
    public static final String HISTORY_ID = GuiSession.ARGUMENT_PREFIX + "preview-history-id";
    public static final String HISTORY_COMPLETED_AT = GuiSession.ARGUMENT_PREFIX + "preview-history-completed-at";

    public static final String DRAFT = "create-draft";
    public static final String BUY_AMOUNT = "buy-amount";
    public static final String BID_OFFER = "bid-offer";
    public static final String AMOUNT_EDITOR = "amount-editor";
    public static final String RECLAIM_KIND = "confirm-reclaim-kind";
    public static final String RECLAIM_QUERY = "bulk-reclaim-query";

    // Worked out by a screen's 'prepare' for its 'render'.
    public static final String PAGE_RESULT = "page-result";
    public static final String LISTING = "target-listing-resolved";
    public static final String SCOPE = "target-listing-scope";
    public static final String HISTORY_ENTRY = "preview-history";
    public static final String PROVIDER = "economy-provider";

    private SessionKeys() {
    }

    public static String filter(String dimension) {
        return "filter-" + dimension.toLowerCase(Locale.ROOT);
    }

    public static String sort(String dimension) {
        return "sort-" + dimension.toLowerCase(Locale.ROOT);
    }
}