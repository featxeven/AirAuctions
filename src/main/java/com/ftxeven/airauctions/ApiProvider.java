package com.ftxeven.airauctions;

import com.ftxeven.airauctions.api.AirAuctionsApi;
import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.database.query.HistoryQuery;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.database.query.ListingSort;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.util.ItemDisplay;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

// AirAuctionsApi over the plugin's own services
final class ApiProvider implements AirAuctionsApi {

    private final ServiceManager services;
    private final ConfigManager configs;

    ApiProvider(ServiceManager services,
                ConfigManager configs) {
        this.services = services;
        this.configs = configs;
    }

    // Listings

    @Override
    public Optional<Listing> listing(String id) {
        return services.listings().find(id);
    }

    @Override
    public List<Listing> listings() {
        return services.listings().findAll(ListingQuery.builder(ListingScope.ACTIVE, 1)
                .sort(ListingSort.NEWEST)
                .build());
    }

    @Override
    public List<Listing> listings(UUID owner,
                                  ListingScope scope) {
        return services.listings().findAll(ListingQuery.owned(owner, scope));
    }

    @Override
    public List<BidEntry> bids(String listingId) {
        return services.listings().findBid(listingId)
                .map(bid -> services.bids().bidEntries(listingId, 1, Integer.MAX_VALUE).items())
                .orElseGet(List::of);
    }

    @Override
    public List<String> economies() {
        return services.economy().providers().stream()
                .map(EconomyProvider::id)
                .toList();
    }

    // Actions

    @Override
    public boolean canList(Player seller,
                           ItemStack item,
                           int amount) {
        return amount > 0
                && !item.getType().isAir()
                && services.validator().checkItem(seller, item, amount).ok();
    }

    @Override
    public void list(Player seller,
                     ListingDraft draft) {
        if (draft.amount() < 1) {
            services.notices().send(seller, Denial.INVALID_AMOUNT);
        } else if (!isValidPrice(draft.price(), draft.economyId())) {
            services.notices().send(seller, Denial.INVALID_PRICE);
        } else {
            services.creation().create(seller, draft,
                    ItemDisplay.placeholders(draft.itemSnapshot(), draft.amount(), configs.lang()));
        }
    }

    @Override
    public boolean buy(Player buyer,
                       String listingId,
                       int amount) {
        return act(buyer, listingId, listing -> listing instanceof Listing.Auction auction
                ? services.auctions().purchase(buyer, auction, amount)
                : Outcome.denied(Denial.UNAVAILABLE));
    }

    @Override
    public boolean bid(Player bidder,
                       String listingId,
                       double offer) {
        return act(bidder, listingId, listing -> {
            if (!(listing instanceof Listing.Bid bid)) {
                return Outcome.denied(Denial.UNAVAILABLE);
            }

            return isValidPrice(offer, bid.info().economy())
                    ? services.bids().placeBid(bidder, bid, offer)
                    : Outcome.denied(Denial.INVALID_PRICE);
        });
    }

    @Override
    public boolean cancel(Player seller,
                          String listingId) {
        return act(seller, listingId, listing -> services.listings().cancel(seller, listing));
    }

    @Override
    public boolean delete(String listingId,
                          CommandSender by) {
        return services.listings().find(listingId)
                .map(listing -> services.listings().delete(listing, by))
                .orElse(false);
    }

    // Players

    @Override
    public CompletableFuture<Void> load(UUID uuid) {
        return CompletableFuture.runAsync(() -> services.players().find(uuid), Scheduler::runAsync);
    }

    @Override
    public Optional<PlayerData> player(UUID uuid) {
        return services.players().find(uuid);
    }

    @Override
    public int slotsInUse(UUID uuid) {
        return services.listings().slotsInUse(uuid);
    }

    @Override
    public int maxListings(UUID uuid) {
        return services.validator().maxActiveListings(uuid);
    }

    @Override
    public CompletableFuture<Integer> addExtraSlots(UUID uuid,
                                                    int amount) {
        return async(() -> services.players().adjustExtraSlots(uuid, amount).total());
    }

    // History

    @Override
    public CompletableFuture<List<HistoryEntry>> history(UUID uuid,
                                                         int limit) {
        HistoryQuery query = HistoryQuery.builder(Math.max(1, limit))
                .player(uuid)
                .role(HistoryQuery.Role.EITHER)
                .sort(ListingSort.NEWEST)
                .page(1)
                .build();

        return async(() -> List.copyOf(services.history().query(query).items()));
    }

    @Override
    public CompletableFuture<Map<String, Double>> earned(UUID uuid,
                                                         @Nullable Instant since) {
        return async(() -> services.history().earned(uuid, since));
    }

    @Override
    public CompletableFuture<Map<String, Double>> spent(UUID uuid,
                                                        @Nullable Instant since) {
        return async(() -> services.history().spent(uuid, since));
    }

    @Override
    public CompletableFuture<Map<String, Double>> volume(@Nullable Instant since) {
        return async(() -> services.history().volume(since));
    }

    // Internals

    // runs 'action' on a listing still on sale, telling the player why when it's refused
    private boolean act(Player player,
                        String listingId,
                        Function<Listing, Outcome<Void>> action) {
        Listing listing = services.listings().find(listingId)
                .filter(found -> services.listings().belongsToScope(found, ListingScope.ACTIVE))
                .orElse(null);

        if (listing == null) {
            services.notices().send(player, Denial.UNAVAILABLE);
            return false;
        }

        Map<String, String> placeholders = ItemDisplay.placeholders(
                listing.info().item(), listing.deliverableAmount(), configs.lang());

        return !services.notices().report(player, action.apply(listing), placeholders);
    }

    // what reading a typed price would have refused
    private boolean isValidPrice(double price,
                                 String economyId) {
        return Double.isFinite(price) && price > 0 && services.economy().get(economyId)
                .map(provider -> provider.allowDecimals() || price == Math.floor(price))
                .orElse(false);
    }

    private static <T> CompletableFuture<T> async(Supplier<T> task) {
        return CompletableFuture.supplyAsync(task, Scheduler::runAsync);
    }
}