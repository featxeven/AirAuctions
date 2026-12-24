package com.ftxeven.airauctions.service.listing;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.cache.WriteBehind;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.database.DatabaseManager;
import com.ftxeven.airauctions.database.cache.CacheManager;
import com.ftxeven.airauctions.database.cache.ListingCache;
import com.ftxeven.airauctions.database.query.FacetCounts;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.database.repository.ListingMetadataResolver;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingStatus;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.*;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

public final class ListingService {

    private final DatabaseManager database;
    private final CacheManager cache;
    private final ConfigManager configs;
    private final EconomyService economy;
    private final ListingMetadataService metadata;
    private final PlayerService players;
    private final Messenger messenger;

    public ListingService(DatabaseManager database,
                          CacheManager cache,
                          ConfigManager configs,
                          EconomyService economy,
                          ListingMetadataService metadata,
                          PlayerService players,
                          Messenger messenger) {
        this.database = database;
        this.cache = cache;
        this.configs = configs;
        this.economy = economy;
        this.metadata = metadata;
        this.players = players;
        this.messenger = messenger;
    }

    // Lookup

    public Optional<Listing> find(String id) {
        return cache.listings().find(id);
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

    // combined count across every non-history scope (active + expired + storage)
    public int totalCount(UUID owner) {
        int total = 0;
        for (ListingScope scope : ListingScope.values()) {
            total += count(owner, scope);
        }

        return total;
    }

    private ListingQuery bounded(ListingQuery query) {
        return query.validAsOf(Instant.now(), configs.main()::purgeDelaySeconds);
    }

    public List<Listing.Info> dueToExpire() {
        return cache.listings().dueToExpire(Instant.now());
    }

    public boolean belongsToScope(Listing listing,
                                  ListingScope scope) {
        Listing.Info info = listing.info();
        if (!scope.statuses().contains(info.status())) {
            return false;
        }

        return ListingCache.isValid(info, scope, configs.main().purgeDelaySeconds(scope), Instant.now());
    }

    public Optional<ListingScope> resolveScope(Listing listing) {
        for (ListingScope scope : ListingScope.values()) {
            if (belongsToScope(listing, scope)) {
                return Optional.of(scope);
            }
        }

        return Optional.empty();
    }

    // Slots

    // every scope a player's own active GUI draws listings from: ACTIVE itself, plus whatever
    // listings.show-in-active adds
    public Set<ListingScope> activeGridScopes() {
        EnumSet<ListingScope> scopes = EnumSet.of(ListingScope.ACTIVE);
        scopes.addAll(configs.main().listings().showInActive());
        return scopes;
    }

    // a listing holds one of a player's listing slots for as long as it is drawn in their active grid, so slots are
    // counted over exactly the scopes that grid draws. Each scope finds its owner its own way (the seller for
    // ACTIVE and EXPIRED, the winning bidder for STORAGE), which ListingCache resolves per scope
    public int slotsInUse(UUID owner) {
        ListingQuery.Builder query = ListingQuery.builder(ListingScope.ACTIVE, 1).owner(owner);
        activeGridScopes().forEach(query::include);
        return cache.listings().count(bounded(query.build()));
    }

    // Creation support

    @SuppressWarnings("unchecked")
    public <T extends Listing> T create(T listing) {
        T created = (T) database.listings().create(listing);
        cache.listings().index(created);
        return created;
    }

    public ListingMetadataResolver.Metadata resolveMetadata(ItemStack item) {
        return metadata.resolve(item);
    }

    public Map<String, String> creationPlaceholders(Player seller,
                                                    ItemStack item,
                                                    int amount,
                                                    String economyId,
                                                    double price,
                                                    EconomyService.ChargeResult fee) {
        Map<String, String> placeholders = ItemDisplay.placeholders(item, amount, configs.lang());
        placeholders.put("seller", seller.getName());
        economy.formatInto(placeholders, "price", economyId, price);
        economy.formatInto(placeholders, "fee", economyId, fee);
        return placeholders;
    }

    // Stock

    public OptionalInt reduceStock(String id,
                                   int amount) {
        OptionalInt remaining = cache.listings().tryReduceStock(id, amount);
        remaining.ifPresent(ignored -> persistAsync(
                () -> database.listings().reduceAuctionAmount(id, amount),
                "stock reduction for listing " + id));
        return remaining;
    }

    // Bidding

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

    public PageResult<BidEntry> bidEntries(String listingId,
                                           int page,
                                           int pageSize) {
        return cache.listings().bidEntries(listingId, page, pageSize)
                .orElseGet(() -> database.listings().bidEntries(listingId, page, pageSize));
    }

    public void markBidReminderShown(String id) {
        cache.listings().incrementBidReminders(id);
        persistAsync(
                () -> database.listings().incrementBidReminders(id),
                "reminder counter for listing " + id);
    }

    // Status transitions

    public Optional<Instant> transition(String id,
                                        ListingStatus status) {
        Optional<Instant> endedAt = cache.listings().tryTransition(id, status);
        endedAt.ifPresent(instant -> persistAsync(
                () -> database.listings().updateStatus(id, status, instant),
                "status update for listing " + id));
        return endedAt;
    }

    // Cancellation

    public boolean ownsActive(UUID seller,
                              Listing.Info info) {
        return info.seller().equals(seller) && info.status() == ListingStatus.ACTIVE;
    }

    public Outcome<Void> eligibleToCancel(Player seller,
                                          Listing listing) {
        if (!ownsActive(seller.getUniqueId(), listing.info())) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        if (listing instanceof Listing.Bid bid && bid.currentBidder() != null) {
            return Outcome.denied("bids.cancel.errors.has-bids");
        }

        if (!configs.main().listings().instantCancel()) {
            return Outcome.success();
        }

        boolean dropOnFull = configs.main().listings().dropOnFullInventory();
        if (ItemDelivery.rejects(seller, listing.info().item(), listing.deliverableAmount(), dropOnFull)) {
            return Outcome.denied("listings.cancel.errors.inventory-full");
        }

        return Outcome.success();
    }

    // shared by both listing types
    public Outcome<CancelSuccess> cancel(Player seller,
                                         Listing listing) {
        if (eligibleToCancel(seller, listing) instanceof Outcome.Denied<Void> denied) {
            return denied.as();
        }

        Listing.Info info = listing.info();
        int amount = listing.deliverableAmount();

        if (!configs.main().listings().instantCancel()) {
            if (transition(info.id(), ListingStatus.CANCELLED).isEmpty()) {
                return Outcome.denied(Denial.UNAVAILABLE);
            }

            messenger.send(seller, Message.of(
                    configs.lang().get("listings.cancel.success"),
                    ItemDisplay.placeholders(info.item(), amount, configs.lang())));
            return Outcome.success(new CancelSuccess(amount, Optional.empty()));
        }

        ItemDelivery.Result delivery = deliver(seller, listing);
        if (delivery == ItemDelivery.Result.REJECTED) {
            // eligibleToCancel already confirmed this fits
            return Outcome.denied("listings.cancel.errors.inventory-full");
        }

        messenger.send(seller, Message.of(
                configs.lang().get("listings.cancel.instant.success"),
                ItemDisplay.placeholders(info.item(), amount, configs.lang())));
        if (delivery == ItemDelivery.Result.DROPPED) {
            messenger.send(seller, Message.of(configs.lang().get("listings.cancel.instant.dropped"), Map.of()));
        }

        return Outcome.success(new CancelSuccess(amount, Optional.of(delivery)));
    }

    // Deletion

    public Outcome<Void> eligibleToDelete(Player admin) {
        return admin.hasPermission(Permissions.command("delete"))
                ? Outcome.success()
                : Outcome.denied(Denial.UNAVAILABLE);
    }

    public void delete(Listing listing) {
        String id = listing.info().id();
        cache.listings().remove(id);
        persistAsync(() -> database.listings().delete(id), "deletion of listing " + id);
    }

    public ItemDelivery.Result deliver(Player player,
                                       Listing listing) {
        boolean dropOnFull = configs.main().listings().dropOnFullInventory();
        ItemDelivery.Result result = ItemDelivery.give(
                player,
                listing.info().item(),
                listing.deliverableAmount(),
                dropOnFull);
        if (result != ItemDelivery.Result.REJECTED) {
            delete(listing);
        }

        return result;
    }

    public void notifySellerOfDeletion(Listing.Info info,
                                       CommandSender admin) {
        if (!deletionFeedbackAllowed(admin, info.seller())) {
            return;
        }

        Map<String, String> placeholders = ItemDisplay.placeholders(info.item(), info.amount(), configs.lang());
        placeholders.put("player", adminDisplayName(admin));
        messenger.send(Bukkit.getPlayer(info.seller()),
                Message.of(configs.lang().get("listings.delete.notify-seller"), placeholders));
    }

    public void notifyAdminOfDeletion(Listing.Info info,
                                      CommandSender admin) {
        Map<String, String> placeholders = ItemDisplay.placeholders(info.item(), info.amount(), configs.lang());
        placeholders.put("id", info.id());
        placeholders.put("seller", players.name(info.seller()));
        messenger.send(admin, Message.of(configs.lang().get("listings.delete.success"), placeholders));
    }

    public boolean deletionFeedbackAllowed(CommandSender admin,
                                           UUID target) {
        if (admin instanceof Player player) {
            return !player.getUniqueId().equals(target);
        }

        return configs.main().general().consoleFeedback();
    }

    public String adminDisplayName(CommandSender admin) {
        return admin instanceof Player player
                ? player.getName()
                : configs.lang().get("general.console-name").getFirst();
    }

    // Creation - finalize

    public void finalizeCreation(Player seller,
                                 ItemStack snapshot,
                                 int amount,
                                 int slot,
                                 EconomyProvider provider,
                                 EconomyService.ChargeResult fee,
                                 Function<ItemStack, Optional<Prepared>> prepare,
                                 Consumer<Prepared> onListed) {
        Map<String, String> refusal = economy.feeShortfall(seller, provider, fee);
        Runnable itemChanged = () ->
                messenger.send(seller, Message.of(configs.lang().get("errors.item.changed"), refusal));

        if (!ItemWithdrawal.has(seller.getInventory(), snapshot, amount)) {
            itemChanged.run();
            return;
        }

        ItemStack listedItem = snapshot.clone();
        listedItem.setAmount(amount);

        Optional<Prepared> prepared = prepare.apply(listedItem);
        if (prepared.isEmpty()) {
            messenger.send(seller,
                    Message.of(configs.lang().get("errors.economy.insufficient-funds-fee"), refusal));
            return;
        }

        commitAndWithdraw(
                seller,
                snapshot,
                amount,
                slot,
                provider,
                fee,
                prepared.get(),
                itemChanged,
                () -> onListed.accept(prepared.get()));
    }

    // persists the listing, then takes the item from the seller's inventory on their own thread
    private void commitAndWithdraw(Player seller,
                                   ItemStack snapshot,
                                   int amount,
                                   int slot,
                                   EconomyProvider provider,
                                   EconomyService.ChargeResult fee,
                                   Prepared prepared,
                                   Runnable onItemChanged,
                                   Runnable onListed) {
        Scheduler.runAsync(() -> {
            Listing created = create(prepared.listing());

            Scheduler.runEntity(seller, () -> {
                Inventory inventory = seller.getInventory();
                if (!ItemWithdrawal.has(inventory, snapshot, amount)) {
                    rollbackCreation(created, seller.getUniqueId(), provider, fee);
                    onItemChanged.run();
                    return;
                }

                ItemWithdrawal.take(inventory, snapshot, amount, slot);
                onListed.run();
            }, () -> rollbackCreation(created, seller.getUniqueId(), provider, fee));
        });
    }

    // undoes a listing that was already persisted (and its fee already charged) once it turns
    // out, back on the seller's own thread, that they no longer actually have the item
    private void rollbackCreation(Listing created,
                                  UUID seller,
                                  EconomyProvider provider,
                                  EconomyService.ChargeResult fee) {
        Scheduler.runAsync(() -> {
            delete(created);
            if (!fee.waived()) {
                players.payout(seller, provider.id(), fee.amount());
            }
        });
    }

    // Purging

    public void purgeDue(ListingScope scope,
                         int purgeDelaySeconds) {
        if (purgeDelaySeconds < 0) {
            return;
        }

        Instant cutoff = Instant.now().minusSeconds(purgeDelaySeconds);
        List<String> due = cache.listings().dueToPurge(scope, cutoff);
        for (String id : due) {
            cache.listings().remove(id);
        }

        if (!due.isEmpty()) {
            persistAsync(
                    () -> due.forEach(id -> database.listings().delete(id)),
                    "purge of " + due.size() + " " + scope + " listings");
        }
    }

    // Maintenance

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

    // Results

    public record Prepared(Listing listing, Map<String, String> placeholders) {}

    public record CancelSuccess(int amount, Optional<ItemDelivery.Result> delivery) {}
}