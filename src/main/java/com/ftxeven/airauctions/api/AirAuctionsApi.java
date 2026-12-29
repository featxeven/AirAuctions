package com.ftxeven.airauctions.api;

import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.PlayerData;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

// what other plugins can ask of AirAuctions. Listings and their bids are held in memory and answer right away.
// Player data is cached for a few minutes: 'load' it first, or reading it may reach the database
public interface AirAuctionsApi {

    static AirAuctionsApi get() {
        RegisteredServiceProvider<AirAuctionsApi> registration =
                Bukkit.getServicesManager().getRegistration(AirAuctionsApi.class);

        if (registration == null) {
            throw new IllegalStateException("AirAuctions is not enabled");
        }

        return registration.getProvider();
    }

    // Listings: snapshots, ask again to see them change

    Optional<Listing> listing(String id);

    // everything on sale, newest first
    List<Listing> listings();

    // in STORAGE these are the ones 'owner' won, not the ones they sold
    List<Listing> listings(UUID owner,
                           ListingScope scope);

    // highest offer first, empty for an auction
    List<BidEntry> bids(String listingId);

    // ids of the active currencies, as listings and drafts carry them
    List<String> economies();

    // Actions: as if the player did it, so it's checked, charged and announced, and they're told why when it's
    // refused. Call on the player's thread

    // whether the item, and where the player is, allow listing it. Price, fee and slot limits aren't checked
    boolean canList(Player seller,
                    ItemStack item,
                    int amount);

    // the item comes out of the seller's inventory. 'ListingCreatedEvent' follows once it is up
    void list(Player seller,
              ListingDraft draft);

    // all or part of an auction, false when nothing was bought
    boolean buy(Player buyer,
                String listingId,
                int amount);

    // false when the offer didn't go in
    boolean bid(Player bidder,
                String listingId,
                double offer);

    boolean cancel(Player seller,
                   String listingId);

    // a staff removal: a leading bidder is refunded and those concerned are told. No permission is checked,
    // false when there is no such listing
    boolean delete(String listingId,
                   CommandSender by);

    // Players

    // reads a player in. May complete off the server's threads
    CompletableFuture<Void> load(UUID uuid);

    // name, extra slots and money waiting for them
    Optional<PlayerData> player(UUID uuid);

    int slotsInUse(UUID uuid);

    // extra slots included, -1 when unlimited. Permission limits only count while they're online
    int maxListings(UUID uuid);

    // a negative amount takes slots away. Completes with the extra slots they have now
    CompletableFuture<Integer> addExtraSlots(UUID uuid,
                                             int amount);

    // History: only what is still kept, see 'listings.max-history'

    // what they sold and bought, newest first
    CompletableFuture<List<HistoryEntry>> history(UUID uuid,
                                                  int limit);

    // totals by currency id, all time when 'since' is null
    CompletableFuture<Map<String, Double>> earned(UUID uuid,
                                                  @Nullable Instant since);

    CompletableFuture<Map<String, Double>> spent(UUID uuid,
                                                 @Nullable Instant since);

    CompletableFuture<Map<String, Double>> volume(@Nullable Instant since);
}