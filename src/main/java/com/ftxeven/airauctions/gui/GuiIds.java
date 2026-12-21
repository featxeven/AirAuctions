package com.ftxeven.airauctions.gui;

import com.ftxeven.airauctions.model.ListingType;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;

public final class GuiIds {

    public static final String CATEGORIES = "browsing/categories";
    public static final String MARKET = "browsing/market";
    public static final String SEARCH = "browsing/search";
    public static final String VIEW_BID = "browsing/view_bid";
    public static final String VIEW_SHULKER = "browsing/view_shulker";

    public static final String PLAYER_ACTIVE = "player/active";
    public static final String PLAYER_EXPIRED = "player/expired";
    public static final String PLAYER_STORAGE = "player/storage";
    public static final String PLAYER_HISTORY = "player/history";

    public static final String TARGET_ACTIVE = "target/active";
    public static final String TARGET_EXPIRED = "target/expired";
    public static final String TARGET_STORAGE = "target/storage";
    public static final String TARGET_HISTORY = "target/history";

    public static final String BUY = "confirm/buy";
    public static final String BUY_SHULKER = "confirm/buy_shulker";
    public static final String BUY_AMOUNT = "confirm/buy_amount";
    public static final String PLACE_BID = "confirm/place_bid";
    public static final String CANCEL = "confirm/cancel";
    public static final String DELETE = "confirm/delete";
    public static final String AUCTION_DRAFT = "confirm/auction";
    public static final String BID_DRAFT = "confirm/bid";

    private GuiIds() {
    }

    public static String draft(ListingType type) {
        return type == ListingType.AUCTION ? AUCTION_DRAFT : BID_DRAFT;
    }

    public static String confirm(ReclaimService.ReclaimKind kind) {
        return switch (kind) {
            case CLAIM -> "confirm/claim";
            case COLLECT -> "confirm/collect";
        };
    }

    public static String confirmAll(ReclaimService.ReclaimKind kind) {
        return confirm(kind) + "_all";
    }
}