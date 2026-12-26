package com.ftxeven.airauctions.service.listing;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.cache.WriteBehind;
import com.ftxeven.airauctions.database.DatabaseManager;
import com.ftxeven.airauctions.database.cache.CacheManager;
import com.ftxeven.airauctions.database.cache.ListingCache;
import com.ftxeven.airauctions.database.query.FacetCounts;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.database.repository.ListingMetadataResolver;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingStatus;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Notices;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.discord.DiscordService;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.ItemDelivery;
import com.ftxeven.airauctions.util.ItemDisplay;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

// stored listings: reading them, moving them between states, handing them over and getting rid of them
public final class ListingService {

    private final DatabaseManager database;
    private final CacheManager cache;
    private final ConfigManager configs;
    private final EconomyService economy;
    private final ListingMetadataService metadata;
    private final PlayerService players;
    private final Notices notices;
    private final DiscordService discord;

    public ListingService(DatabaseManager database,
                          CacheManager cache,
                          ConfigManager configs,
                          EconomyService economy,
                          ListingMetadataService metadata,
                          PlayerService players,
                          Notices notices,
                          DiscordService discord) {
        this.database = database;
        this.cache = cache;
        this.configs = configs;
        this.economy = economy;
        this.metadata = metadata;
        this.players = players;
        this.notices = notices;
        this.discord = discord;
    }

    // Lookup

    public Optional<Listing> find(String id) {
        return cache.listings().find(id);
    }

    public Optional<Listing.Bid> findBid(String id) {
        return find(id).filter(Listing.Bid.class::isInstance).map(Listing.Bid.class::cast);
    }

    public List<String> findRecentIds(int limit) {
        return cache.listings().recentIds(limit);
    }

    public List<Listing> findAll(ListingQuery query) {
        return cache.listings().findAll(bounded(query));
    }

    public PageResult<Listing> query(ListingQuery query) {
        return cache.listings().query(bounded(query));
    }

    public FacetCounts facets(ListingQuery query) {
        return cache.listings().facets(bounded(query));
    }

    public int count(UUID owner,
                     ListingScope scope) {
        return cache.listings().count(bounded(ListingQuery.owned(owner, scope)));
    }

    // across every scope (active, expired and storage)
    public int totalCount(UUID owner) {
        int total = 0;

        for (ListingScope scope : ListingScope.values()) {
            total += count(owner, scope);
        }

        return total;
    }

    public PageResult<BidEntry> bidEntries(String listingId,
                                           int page,
                                           int pageSize) {
        return cache.listings().bidEntries(listingId, page, pageSize)
                .orElseGet(() -> database.listings().bidEntries(listingId, page, pageSize));
    }

    public List<Listing.Info> dueToExpire() {
        return cache.listings().dueToExpire(Instant.now());
    }

    // Scopes and slots

    public boolean belongsToScope(Listing listing,
                                  ListingScope scope) {
        Listing.Info info = listing.info();

        return scope.statuses().contains(info.status())
                && ListingCache.isValid(info, scope, configs.main().purgeDelaySeconds(scope), Instant.now());
    }

    public Optional<ListingScope> resolveScope(Listing listing) {
        for (ListingScope scope : ListingScope.values()) {
            if (belongsToScope(listing, scope)) {
                return Optional.of(scope);
            }
        }

        return Optional.empty();
    }

    // what a player's own active GUI draws: ACTIVE, plus whatever listings.show-in-active adds
    public Set<ListingScope> activeGridScopes() {
        EnumSet<ListingScope> scopes = EnumSet.of(ListingScope.ACTIVE);
        scopes.addAll(configs.main().listings().showInActive());
        return scopes;
    }

    // a listing holds a slot for as long as it is drawn in the active grid
    public int slotsInUse(UUID owner) {
        ListingQuery.Builder query = ListingQuery.builder(ListingScope.ACTIVE, 1).owner(owner);
        activeGridScopes().forEach(query::include);
        return cache.listings().count(bounded(query.build()));
    }

    // Changes

    @SuppressWarnings("unchecked")
    public <T extends Listing> T create(T listing) {
        T created = (T) database.listings().create(listing);
        cache.listings().index(created);
        return created;
    }

    public ListingMetadataResolver.Metadata resolveMetadata(ItemStack item) {
        return metadata.resolve(item);
    }

    // the stock left, empty when there wasn't enough. An auction with none left is over
    public OptionalInt reduceStock(String id,
                                   int amount) {
        OptionalInt remaining = cache.listings().tryReduceStock(id, amount);

        if (remaining.isPresent()) {
            persistAsync(
                    () -> database.listings().reduceAuctionAmount(id, amount),
                    "stock reduction for listing " + id);

            if (remaining.getAsInt() <= 0) {
                transition(id, ListingStatus.ENDED);
            }
        }

        return remaining;
    }

    public OptionalInt placeBid(Listing.Bid expected,
                                UUID bidder,
                                double offer,
                                Instant newExpiresAt) {
        String id = expected.info().id();
        OptionalInt totalBidders = cache.listings().tryPlaceBid(expected, bidder, offer, newExpiresAt);

        totalBidders.ifPresent(ignored -> persistAsync(
                () -> database.listings().placeBid(id, bidder, offer, newExpiresAt),
                "bid on listing " + id));

        return totalBidders;
    }

    public void markBidReminderShown(String id) {
        cache.listings().incrementBidReminders(id);
        persistAsync(
                () -> database.listings().incrementBidReminders(id),
                "reminder counter for listing " + id);
    }

    public Optional<Instant> transition(String id,
                                        ListingStatus status) {
        Optional<Instant> endedAt = cache.listings().tryTransition(id, status);

        endedAt.ifPresent(instant -> persistAsync(
                () -> database.listings().updateStatus(id, status, instant),
                "status update for listing " + id));

        return endedAt;
    }

    // Cancelling

    public Outcome<Void> checkCancel(Player seller,
                                     Listing listing) {
        Listing.Info info = listing.info();

        if (!info.seller().equals(seller.getUniqueId()) || info.status() != ListingStatus.ACTIVE) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (listing instanceof Listing.Bid bid && bid.hasLeader()) {
            return Outcome.denied("bids.cancel.errors.has-bids");
        }

        return configs.main().listings().instantCancel()
                ? checkRoom(seller, info.item(), listing.deliverableAmount(), "listings.cancel.errors.inventory-full")
                : Outcome.success();
    }

    public Outcome<Void> cancel(Player seller,
                                Listing listing) {
        Outcome<Void> check = checkCancel(seller, listing);

        if (!check.ok()) {
            return check;
        }

        if (configs.main().listings().instantCancel()) {
            return handOver(seller, listing, "listings.cancel.instant.success", "listings.cancel.instant.dropped")
                    ? Outcome.success()
                    : Outcome.denied("listings.cancel.errors.inventory-full");
        }

        Listing.Info info = listing.info();

        if (transition(info.id(), ListingStatus.CANCELLED).isEmpty()) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        notices.send(seller, "listings.cancel.success",
                ItemDisplay.placeholders(info.item(), listing.deliverableAmount(), configs.lang()));

        return Outcome.success();
    }

    // Handing items over

    public Outcome<Void> checkRoom(Player player,
                                   ItemStack item,
                                   int amount,
                                   String deniedKey) {
        return ItemDelivery.rejects(player, item, amount, dropsOnFull())
                ? Outcome.denied(deniedKey)
                : Outcome.success();
    }

    public ItemDelivery.Result give(Player player,
                                    ItemStack item,
                                    int amount) {
        return ItemDelivery.give(player, item, amount, dropsOnFull());
    }

    // gives what the listing holds, and takes it off the books unless it didn't fit
    public ItemDelivery.Result deliver(Player player,
                                       Listing listing) {
        ItemDelivery.Result result = give(player, listing.info().item(), listing.deliverableAmount());

        if (result != ItemDelivery.Result.REJECTED) {
            remove(listing);
        }

        return result;
    }

    // 'deliver', telling the player how it went. False when it didn't fit
    public boolean handOver(Player player,
                            Listing listing,
                            String successKey,
                            String droppedKey) {
        int amount = listing.deliverableAmount();
        ItemDelivery.Result result = deliver(player, listing);

        if (result == ItemDelivery.Result.REJECTED) {
            return false;
        }

        notices.send(player, successKey,
                ItemDisplay.placeholders(listing.info().item(), amount, configs.lang()));

        if (result == ItemDelivery.Result.DROPPED) {
            notices.send(player, droppedKey);
        }

        return true;
    }

    // Deleting

    public Outcome<Void> checkDelete(Player admin) {
        return admin.hasPermission(Permissions.command("delete"))
                ? Outcome.success()
                : Outcome.denied(Denial.UNAVAILABLE);
    }

    // an admin removing a listing: a leading bidder is refunded, and whoever it concerns hears about it
    public void delete(Listing listing,
                       CommandSender admin) {
        Listing.Info info = listing.info();
        remove(listing);

        String adminName = admin instanceof Player
                ? admin.getName()
                : configs.lang().get("general.console-name").getFirst();
        String sellerName = players.name(info.seller());

        Map<String, String> placeholders = ItemDisplay.placeholders(info.item(), info.amount(), configs.lang());
        placeholders.put("id", info.id());
        placeholders.put("seller", sellerName);
        placeholders.put("player", adminName);

        notices.send(admin, "listings.delete.success", placeholders);

        if (hears(admin, info.seller())) {
            notices.send(info.seller(), "listings.delete.notify-seller", placeholders);
        }

        if (listing instanceof Listing.Bid bid && bid.hasLeader() && info.status() == ListingStatus.ACTIVE) {
            players.refund(bid.currentBidder(), info.economy(), bid.currentPrice());

            if (hears(admin, bid.currentBidder())) {
                Map<String, String> refund = new HashMap<>(placeholders);
                economy.formatInto(refund, "refund", info.economy(), bid.currentPrice());
                notices.send(bid.currentBidder(), "bids.end.errors.deleted", refund);
            }
        }

        double price = switch (listing) {
            case Listing.Auction auction -> auction.price();
            case Listing.Bid bid -> bid.currentPrice();
        };

        Map<String, String> embed = new HashMap<>();
        economy.formatInto(embed, "price", info.economy(), price);
        embed.put("target", sellerName);
        embed.put("player", adminName);
        discord.post(DiscordService.Event.LISTING_DELETED, info, embed);
    }

    // removes without refunds or messages
    public void remove(Listing listing) {
        String id = listing.info().id();
        cache.listings().remove(id);
        persistAsync(() -> database.listings().delete(id), "deletion of listing " + id);
    }

    // Purging and maintenance

    public void purgeDue(ListingScope scope,
                         int purgeDelaySeconds) {
        if (purgeDelaySeconds < 0) {
            return;
        }

        List<String> due = cache.listings().dueToPurge(scope, Instant.now().minusSeconds(purgeDelaySeconds));
        due.forEach(id -> cache.listings().remove(id));

        if (!due.isEmpty()) {
            persistAsync(
                    () -> due.forEach(id -> database.listings().delete(id)),
                    "purge of " + due.size() + " " + scope + " listings");
        }
    }

    public int resyncMetadata(ListingMetadataResolver resolver) {
        int updated = cache.listings().resyncMetadata(resolver);

        if (updated > 0) {
            persistAsync(() -> database.listings().resyncMetadata(resolver), "metadata resync");
        }

        return updated;
    }

    public int countBySeller(Collection<UUID> sellers) {
        return cache.listings().countBySeller(sellers);
    }

    public int deleteBySeller(Collection<UUID> sellers) {
        int removed = cache.listings().removeBySeller(sellers);

        if (removed > 0) {
            persistAsync(
                    () -> database.listings().deleteBySeller(sellers),
                    "bulk deletion for " + sellers.size() + " sellers");
        }

        return removed;
    }

    // Internals

    private ListingQuery bounded(ListingQuery query) {
        return query.validAsOf(Instant.now(), configs.main()::purgeDelaySeconds);
    }

    private boolean dropsOnFull() {
        return configs.main().listings().dropOnFullInventory();
    }

    // admins aren't told twice about their own listing, and the console only reaches players when configured to
    private boolean hears(CommandSender admin,
                          UUID target) {
        return admin instanceof Player player
                ? !player.getUniqueId().equals(target)
                : configs.main().general().consoleFeedback();
    }

    private void persistAsync(WriteBehind.Write write,
                              String description) {
        cache.writes().append(() -> {
            try {
                write.execute();
            } catch (Exception e) {
                throw new Exception("Could not persist " + description + " (in-memory state is unaffected)", e);
            }
        });
    }
}