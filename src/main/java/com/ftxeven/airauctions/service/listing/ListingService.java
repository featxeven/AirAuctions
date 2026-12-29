package com.ftxeven.airauctions.service.listing;

import com.ftxeven.airauctions.api.event.ListingCancelEvent;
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
import java.util.Set;
import java.util.UUID;

// stored listings: reading them, moving them between states, handing them over and getting rid of them
public final class ListingService {

    private static final int MAX_DELETE_ATTEMPTS = 5;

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

    public Optional<Listing.Auction> findAuction(String id) {
        return find(id).filter(Listing.Auction.class::isInstance).map(Listing.Auction.class::cast);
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

    // Creating

    // stores a listing without putting it up yet
    @SuppressWarnings("unchecked")
    public <T extends Listing> T store(T listing) {
        return (T) database.listings().create(listing);
    }

    // puts a stored listing up
    public void publish(Listing listing) {
        cache.listings().index(listing);
    }

    // drops a stored listing that never went up
    public void discard(Listing listing) {
        database.listings().delete(listing);
    }

    public <T extends Listing> T create(T listing) {
        T created = store(listing);
        publish(created);
        return created;
    }

    public ListingMetadataResolver.Metadata resolveMetadata(ItemStack item) {
        return metadata.resolve(item);
    }

    // Changes: each applies only while the listing is still as the caller saw it, on this server or any other

    // empty when the listing had changed
    public Optional<Listing.Auction> reduceStock(Listing.Auction auction,
                                                 int amount) {
        return cache.listings().reduceStock(auction, amount);
    }

    public Optional<Listing.Bid> placeBid(Listing.Bid expected,
                                          UUID bidder,
                                          double offer,
                                          Instant newExpiresAt) {
        return cache.listings().placeBid(expected, bidder, offer, newExpiresAt);
    }

    public <T extends Listing> Optional<T> transition(T listing,
                                                      ListingStatus status) {
        return cache.listings().transition(listing, status);
    }

    // removes without refunds or messages
    public boolean remove(Listing listing) {
        return cache.listings().remove(listing);
    }

    public void markBidReminderShown(String id) {
        cache.listings().incrementBidReminders(id);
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

        if (!new ListingCancelEvent(seller, listing).callEvent()) {
            return Outcome.denied(Denial.CANCELLED);
        }

        if (configs.main().listings().instantCancel()) {
            return handOver(seller, listing,
                    "listings.cancel.instant.success",
                    "listings.cancel.instant.dropped",
                    "listings.cancel.errors.inventory-full");
        }

        if (transition(listing, ListingStatus.CANCELLED).isEmpty()) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        notices.send(seller, "listings.cancel.success",
                ItemDisplay.placeholders(listing.info().item(), listing.deliverableAmount(), configs.lang()));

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

    // takes the listing off the books, then gives what it holds. REJECTED when it doesn't fit, leaving it
    // where it is. Empty when it had changed, so nothing is given twice
    public Optional<ItemDelivery.Result> deliver(Player player,
                                                 Listing listing) {
        ItemStack item = listing.info().item();
        int amount = listing.deliverableAmount();

        if (ItemDelivery.rejects(player, item, amount, dropsOnFull())) {
            return Optional.of(ItemDelivery.Result.REJECTED);
        }

        return remove(listing)
                ? Optional.of(give(player, item, amount))
                : Optional.empty();
    }

    // 'deliver', telling the player how it went when it worked
    public Outcome<Void> handOver(Player player,
                                  Listing listing,
                                  String successKey,
                                  String droppedKey,
                                  String fullKey) {
        int amount = listing.deliverableAmount();
        ItemDelivery.Result result = deliver(player, listing).orElse(null);

        if (result == null) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (result == ItemDelivery.Result.REJECTED) {
            return Outcome.denied(fullKey);
        }

        notices.send(player, successKey,
                ItemDisplay.placeholders(listing.info().item(), amount, configs.lang()));

        if (result == ItemDelivery.Result.DROPPED) {
            notices.send(player, droppedKey);
        }

        return Outcome.success();
    }

    // Deleting

    public Outcome<Void> checkDelete(Player admin) {
        return admin.hasPermission(Permissions.command("delete"))
                ? Outcome.success()
                : Outcome.denied(Denial.UNAVAILABLE);
    }

    // an admin removing a listing: a leading bidder is refunded, and whoever it concerns hears about it.
    // False when it was already gone
    public boolean delete(Listing listing,
                          CommandSender admin) {
        String id = listing.info().id();
        Listing target = listing;

        // the removal is meant whatever state the listing is in, so take the latest one if it moved on
        for (int attempt = 1; !remove(target); attempt++) {
            target = find(id).orElse(null);

            if (target == null || attempt == MAX_DELETE_ATTEMPTS) {
                notices.send(admin, "listings.delete.errors.not-found", Map.of("id", id));
                return false;
            }
        }

        Listing.Info info = target.info();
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

        if (target instanceof Listing.Bid bid && bid.hasLeader() && info.status() == ListingStatus.ACTIVE) {
            players.refund(bid.currentBidder(), info.economy(), bid.currentPrice());

            if (hears(admin, bid.currentBidder())) {
                Map<String, String> refund = new HashMap<>(placeholders);
                economy.formatInto(refund, "refund", info.economy(), bid.currentPrice());
                notices.send(bid.currentBidder(), "bids.end.errors.deleted", refund);
            }
        }

        double price = switch (target) {
            case Listing.Auction auction -> auction.price();
            case Listing.Bid bid -> bid.currentPrice();
        };

        Map<String, String> embed = new HashMap<>();
        economy.formatInto(embed, "price", info.economy(), price);
        embed.put("target", sellerName);
        embed.put("player", adminName);
        discord.post(DiscordService.Event.LISTING_DELETED, info, embed);

        return true;
    }

    // Purging and maintenance

    public void purgeDue(ListingScope scope,
                         int purgeDelaySeconds) {
        if (purgeDelaySeconds < 0) {
            return;
        }

        cache.listings()
                .dueToPurge(scope, Instant.now().minusSeconds(purgeDelaySeconds))
                .forEach(id -> find(id).ifPresent(this::remove));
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
        return cache.listings().removeBySeller(sellers);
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