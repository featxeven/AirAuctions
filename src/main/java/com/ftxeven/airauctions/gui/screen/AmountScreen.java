package com.ftxeven.airauctions.gui.screen;

import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.action.AmountAction;
import com.ftxeven.airauctions.model.Listing;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Function;

// a screen where a number is picked before confirming: how many to buy, or how much to offer
public abstract class AmountScreen<L extends Listing> extends ListingScreen {

    private final Class<L> type;

    private AmountScreen(ListingGuiManager guis, Class<L> type) {
        super(guis);
        this.type = type;
    }

    @Override
    public final void prepare(Player viewer, GuiSession session) {
        L listing = only(resolveTargetListing(viewer, session));
        EconomyProvider provider = listing != null
                ? services.economy().get(listing.info().economy()).orElse(null)
                : null;

        session.attribute(SessionKeys.PROVIDER, provider);
        session.flagResolver(flags(viewer, session, listing));
        session.attribute(SessionKeys.AMOUNT_EDITOR, editor(session, listing, provider));

        if (listing != null && provider != null) {
            settle(session, listing);
            session.placeholders().putAll(placeholders(viewer, session, listing, provider));
        }
    }

    @Override
    protected final @Nullable Featured featured(Player viewer, GuiSession session) {
        L listing = only(targetListing(session));
        EconomyProvider provider = session.attribute(SessionKeys.PROVIDER, EconomyProvider.class);

        if (listing == null || provider == null) {
            return null;
        }

        return new Featured(
                template(layout(session).listing(), null),
                item(session, listing),
                placeholders(viewer, session, listing, provider),
                flags(viewer, session, listing));
    }

    private @Nullable L only(@Nullable Listing listing) {
        return type.isInstance(listing) ? type.cast(listing) : null;
    }

    abstract Function<String, String> flags(Player viewer, GuiSession session, @Nullable L listing);

    abstract AmountAction.Editor editor(GuiSession session,
                                        @Nullable L listing,
                                        @Nullable EconomyProvider provider);

    // keeps the picked number possible for the listing as it is now
    abstract void settle(GuiSession session, L listing);

    abstract Map<String, String> placeholders(Player viewer,
                                              GuiSession session,
                                              L listing,
                                              EconomyProvider provider);

    abstract ItemStack item(GuiSession session, L listing);

    // confirm/buy_amount
    public static final class Buy extends AmountScreen<Listing.Auction> {

        public Buy(ListingGuiManager guis) {
            super(guis, Listing.Auction.class);
        }

        @Override
        Function<String, String> flags(Player viewer, GuiSession session, Listing.@Nullable Auction auction) {
            return guis.flags().forBuyAmount(viewer, auction, () -> amount(session, auction));
        }

        @Override
        AmountAction.Editor editor(GuiSession session,
                                   Listing.@Nullable Auction auction,
                                   @Nullable EconomyProvider provider) {
            return AmountAction.Editor.quantity(
                    guis,
                    () -> amount(session, auction),
                    amount -> session.attribute(SessionKeys.BUY_AMOUNT, amount),
                    () -> auction != null ? auction.remainingAmount() : 0,
                    () -> auction != null);
        }

        @Override
        void settle(GuiSession session, Listing.Auction auction) {
            session.attribute(SessionKeys.BUY_AMOUNT,
                    Math.clamp(amount(session, auction), 1, auction.remainingAmount()));
        }

        @Override
        Map<String, String> placeholders(Player viewer,
                                         GuiSession session,
                                         Listing.Auction auction,
                                         EconomyProvider provider) {
            return guis.placeholders().forBuyAmount(viewer, auction, provider, amount(session, auction));
        }

        @Override
        ItemStack item(GuiSession session, Listing.Auction auction) {
            ItemStack item = auction.info().item().clone();
            item.setAmount(amount(session, auction));
            return item;
        }

        private int amount(GuiSession session, Listing.@Nullable Auction auction) {
            Integer picked = session.attribute(SessionKeys.BUY_AMOUNT, Integer.class);

            if (picked != null) {
                return picked;
            }

            return auction != null ? auction.remainingAmount() : 0;
        }
    }

    // confirm/place_bid
    public static final class Offer extends AmountScreen<Listing.Bid> {

        public Offer(ListingGuiManager guis) {
            super(guis, Listing.Bid.class);
        }

        @Override
        Function<String, String> flags(Player viewer, GuiSession session, Listing.@Nullable Bid bid) {
            return guis.flags().forPlaceBid(viewer, bid, () -> offer(session, bid));
        }

        @Override
        AmountAction.Editor editor(GuiSession session,
                                   Listing.@Nullable Bid bid,
                                   @Nullable EconomyProvider provider) {
            return AmountAction.Editor.money(
                    guis,
                    "bid",
                    () -> offer(session, bid),
                    amount -> session.attribute(SessionKeys.BID_OFFER, amount),
                    () -> provider,
                    () -> bid != null && provider != null);
        }

        @Override
        void settle(GuiSession session, Listing.Bid bid) {
            session.attribute(SessionKeys.BID_OFFER, offer(session, bid));
        }

        @Override
        Map<String, String> placeholders(Player viewer,
                                         GuiSession session,
                                         Listing.Bid bid,
                                         EconomyProvider provider) {
            return guis.placeholders().forPlaceBid(viewer, bid, provider, offer(session, bid));
        }

        @Override
        ItemStack item(GuiSession session, Listing.Bid bid) {
            return bid.displayItem();
        }

        private double offer(GuiSession session, Listing.@Nullable Bid bid) {
            Double picked = session.attribute(SessionKeys.BID_OFFER, Double.class);

            if (picked != null) {
                return picked;
            }

            return bid != null ? services.bids().nextOfferBounds(bid).min() : 0;
        }
    }
}