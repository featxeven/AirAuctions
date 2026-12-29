package com.ftxeven.airauctions.database.cache;

import com.ftxeven.airauctions.core.cache.WriteBehind;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.database.cache.sync.CacheSync;
import com.ftxeven.airauctions.database.query.FacetCounts;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.database.query.ListingSort;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.database.repository.ListingMetadataResolver;
import com.ftxeven.airauctions.database.repository.ListingRepository;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingStatus;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ListingCache {

    private static final String CHANNEL = "listings";

    private final ListingRepository repository;
    private final CacheSync sync;
    private final WriteBehind writes;
    private final Logger logger;

    private final Map<String, Listing> byId = new ConcurrentHashMap<>();

    private final Map<ListingScope, Set<String>> idsByScope = new EnumMap<>(ListingScope.class);
    private final Map<ListingScope, Map<UUID, Set<String>>> idsByOwner = new EnumMap<>(ListingScope.class);
    private final Map<ListingScope, AtomicLong> versions = new EnumMap<>(ListingScope.class);
    private final Map<ListingScope, Map<ListingSort, SortedView>> views = new EnumMap<>(ListingScope.class);

    // Seller -> every listing ID owned by them, regardless of status
    private final Map<UUID, Set<String>> idsBySeller = new ConcurrentHashMap<>();

    private final Map<String, Map<UUID, BidEntry>> ledgers = new ConcurrentHashMap<>();

    public ListingCache(ListingRepository repository,
                        CacheSync sync,
                        WriteBehind writes,
                        Logger logger) {
        this.repository = repository;
        this.sync = sync;
        this.writes = writes;
        this.logger = logger;

        for (ListingScope scope : ListingScope.values()) {
            idsByScope.put(scope, ConcurrentHashMap.newKeySet());
            idsByOwner.put(scope, new ConcurrentHashMap<>());
            versions.put(scope, new AtomicLong());

            Map<ListingSort, SortedView> bySort = new EnumMap<>(ListingSort.class);

            for (ListingSort sort : ListingSort.values()) {
                bySort.put(sort, new SortedView(scope, sort));
            }

            views.put(scope, bySort);
        }

        sync.subscribe(CHANNEL, this::onRemoteInvalidate);
    }

    // Startup / recovery

    public void loadAll() {
        stored().forEach(this::admit);
    }

    // brings memory back in line with the database, without emptying it first
    public void reload() {
        Set<String> missing = new HashSet<>(byId.keySet());

        for (Listing listing : stored()) {
            missing.remove(listing.info().id());
            admit(listing);
        }

        missing.forEach(this::refresh);
    }

    public int size() {
        return byId.size();
    }

    // Lookup

    public Optional<Listing> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public List<String> recentIds(int limit) {
        return byId.values().stream()
                .sorted(Comparator.comparing((Listing l) -> l.info().createdAt()).reversed())
                .limit(limit)
                .map(l -> l.info().id())
                .toList();
    }

    public PageResult<Listing> query(ListingQuery query) {
        return paginate(
                matching(query),
                query.page(),
                query.pageSize()
        );
    }

    private static <T> PageResult<T> paginate(List<T> sorted,
                                              int requestedPage,
                                              int pageSize) {
        long total = sorted.size();

        if (total == 0) {
            return PageResult.empty(requestedPage);
        }

        int totalPages = Math.max(1, (int) Math.ceil(total / (double) pageSize));
        int page = Math.clamp(requestedPage, 1, totalPages);
        int from = (page - 1) * pageSize;
        int to = Math.min(from + pageSize, sorted.size());

        return new PageResult<>(
                sorted.subList(from, to),
                page,
                totalPages,
                total
        );
    }

    public FacetCounts facets(ListingQuery query) {
        Map<String, Long> byCategory = new LinkedHashMap<>();
        Map<String, Long> byEconomy = new LinkedHashMap<>();
        Map<String, Long> byListingType = new LinkedHashMap<>();

        ListingQuery categoryBase = query.withoutCategory();
        ListingQuery economyBase = query.withoutEconomy();
        ListingQuery typeBase = query.withoutListingType();

        // A single pass over the (already owner/scope-narrowed) candidate set computes all
        // three facet groups together, instead of three separate scans
        for (Listing listing : rawCandidates(query.scopes(), query.owner())) {
            if (matches(listing, categoryBase)) {
                byCategory.merge(listing.info().category(), 1L, Long::sum);
            }

            if (matches(listing, economyBase)) {
                byEconomy.merge(listing.info().economy(), 1L, Long::sum);
            }

            if (matches(listing, typeBase)) {
                byListingType.merge(listing.type().name(), 1L, Long::sum);
            }
        }

        return FacetCounts.of(
                byCategory,
                byEconomy,
                byListingType
        );
    }

    public List<Listing> findAll(ListingQuery query) {
        return matching(query);
    }

    public int count(ListingQuery query) {
        int count = 0;

        for (Listing listing : rawCandidates(query.scopes(), query.owner())) {
            if (matches(listing, query)) {
                count++;
            }
        }

        return count;
    }

    public Optional<PageResult<BidEntry>> bidEntries(String id,
                                                     int page,
                                                     int pageSize) {
        if (!(byId.get(id) instanceof Listing.Bid)) {
            return Optional.empty();
        }

        Map<UUID, BidEntry> ledger = ledgers.get(id);
        if (ledger == null) {
            return Optional.of(PageResult.empty(page));
        }

        List<BidEntry> ranked = new ArrayList<>(ledger.values());
        ranked.sort(BidEntry.HIGHEST_FIRST);

        return Optional.of(paginate(ranked, page, pageSize));
    }

    public int countBySeller(Collection<UUID> sellers) {
        int count = 0;

        for (UUID seller : sellers) {
            Set<String> ids = idsBySeller.get(seller);
            count += ids != null ? ids.size() : 0;
        }

        return count;
    }

    public List<Listing.Info> dueToExpire(Instant now) {
        List<Listing.Info> due = new ArrayList<>();

        for (String id : idsByScope.get(ListingScope.ACTIVE)) {
            Listing listing = byId.get(id);

            if (listing != null && !listing.info().expiresAt().isAfter(now)) {
                due.add(listing.info());
            }
        }

        return due;
    }

    public List<String> dueToPurge(ListingScope scope,
                                   Instant cutoff) {
        List<String> due = new ArrayList<>();

        for (String id : idsByScope.get(scope)) {
            Listing listing = byId.get(id);
            Instant endedAt = listing != null ? listing.info().endedAt() : null;

            if (endedAt != null && !endedAt.isAfter(cutoff)) {
                due.add(id);
            }
        }

        return due;
    }

    // Creation

    // a listing the database already holds
    public void index(Listing listing) {
        apply(listing);
        sync.publish(CHANNEL, listing.info().id());
    }

    // Changes: each applies only while the listing is still as the caller saw it

    // the auction with that much less stock. One with none left is over, in the same change
    public Optional<Listing.Auction> reduceStock(Listing.Auction expected,
                                                 int amount) {
        if (expected.info().status() != ListingStatus.ACTIVE
                || amount <= 0
                || amount > expected.remainingAmount()) {
            return Optional.empty();
        }

        Listing.Auction reduced = new Listing.Auction(
                expected.info(), expected.price(), expected.remainingAmount() - amount);
        Listing.Auction next = reduced.remainingAmount() > 0
                ? reduced
                : withStatus(reduced, ListingStatus.ENDED, Instant.now());

        return commit(expected, next, () -> repository.update(expected, next))
                ? Optional.of(next)
                : Optional.empty();
    }

    public Optional<Listing.Bid> placeBid(Listing.Bid expected,
                                          UUID bidder,
                                          double offer,
                                          Instant newExpiresAt) {
        if (expected.info().status() != ListingStatus.ACTIVE || !expected.accepts(offer)) {
            return Optional.empty();
        }

        String id = expected.info().id();
        boolean newcomer = !ledgers.getOrDefault(id, Map.of()).containsKey(bidder);

        Listing.Bid next = new Listing.Bid(
                withExpiry(expected.info(), newExpiresAt),
                expected.startingPrice(),
                offer,
                bidder,
                expected.totalBidders() + (newcomer ? 1 : 0),
                expected.remindersShown()
        );

        if (!commit(expected, next, () -> repository.placeBid(expected, bidder, offer, newExpiresAt))) {
            return Optional.empty();
        }

        if (!sync.shared()) {
            recordOffer(id, bidder, offer); // when shared, the ledger was just reloaded
        }

        return Optional.of(next);
    }

    public <T extends Listing> Optional<T> transition(T expected,
                                                      ListingStatus status) {
        if (expected.info().status() != ListingStatus.ACTIVE) {
            return Optional.empty();
        }

        T next = withStatus(expected, status, Instant.now());

        return commit(expected, next, () -> repository.update(expected, next))
                ? Optional.of(next)
                : Optional.empty();
    }

    public boolean remove(Listing expected) {
        return commit(expected, null, () -> repository.delete(expected));
    }

    public int removeBySeller(Collection<UUID> sellers) {
        List<String> ids = new ArrayList<>();

        for (UUID seller : sellers) {
            ids.addAll(idsBySeller.getOrDefault(seller, Set.of()));
        }

        if (ids.isEmpty()) {
            return 0;
        }

        writes.flush(); // changes still queued for these listings need their rows
        repository.deleteBySeller(sellers);

        for (String id : ids) {
            forget(id);
            sync.publish(CHANNEL, id);
        }

        return ids.size();
    }

    // not part of a listing's state, so it needs no condition
    public void incrementBidReminders(String id) {
        synchronized (this) {
            if (byId.get(id) instanceof Listing.Bid bid) {
                apply(new Listing.Bid(
                        bid.info(),
                        bid.startingPrice(),
                        bid.currentPrice(),
                        bid.currentBidder(),
                        bid.totalBidders(),
                        bid.remindersShown() + 1
                ));
            }
        }

        writes.append(() -> {
            repository.incrementBidReminders(id);
            sync.publish(CHANNEL, id);
        });
    }

    // Maintenance

    public int resyncMetadata(ListingMetadataResolver resolver) {
        int updated = 0;

        for (Listing listing : byId.values()) {
            ListingMetadataResolver.Metadata metadata = resolver.resolve(listing.info().item());

            if (metadata.category().equals(listing.info().category())
                    && metadata.searchName().equals(listing.info().searchName())) {
                continue;
            }

            synchronized (this) {
                Listing current = byId.get(listing.info().id());

                if (current != null) {
                    apply(withMetadata(current, metadata));
                    updated++;
                }
            }
        }

        return updated;
    }

    // Validity

    public static boolean isExpired(Listing.Info info,
                                    Instant now) {
        return !now.isBefore(info.expiresAt());
    }

    public static boolean isPurged(Listing.Info info,
                                   long purgeDelaySeconds,
                                   Instant now) {
        if (purgeDelaySeconds < 0 || info.endedAt() == null) {
            return false;
        }

        return !now.isBefore(info.endedAt().plusSeconds(purgeDelaySeconds));
    }

    public static boolean isValid(Listing.Info info,
                                  ListingScope scope,
                                  long purgeDelaySeconds,
                                  Instant now) {
        return switch (scope) {
            case ACTIVE -> !isExpired(info, now);
            case EXPIRED, STORAGE -> !isPurged(info, purgeDelaySeconds, now);
        };
    }

    // Committing

    private boolean commit(Listing expected,
                           @Nullable Listing next,
                           BooleanSupplier write) {
        String id = expected.info().id();

        if (!sync.shared()) {
            if (!swap(expected, next)) {
                return false;
            }

            writes.append(() -> {
                if (!write.getAsBoolean()) {
                    throw new IllegalStateException("Stored listing " + id + " doesn't match the one in memory");
                }
            });

            return true;
        }

        boolean stored = false;

        try {
            stored = write.getAsBoolean();
        } catch (RuntimeException e) {
            logger.log(Level.SEVERE, "Could not change listing " + id, e);
        }

        try {
            refresh(id);
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "Could not reload listing " + id, e);
        }

        if (stored) {
            sync.publish(CHANNEL, id);
        }

        return stored;
    }

    private synchronized boolean swap(Listing expected,
                                      @Nullable Listing next) {
        String id = expected.info().id();

        if (!unchanged(byId.get(id), expected)) {
            return false;
        }

        if (next == null) {
            forget(id);
        } else {
            apply(next);
        }

        return true;
    }

    // the in-memory twin of the condition the repositories apply
    private static boolean unchanged(@Nullable Listing current,
                                     Listing expected) {
        if (current == null || current.info().status() != expected.info().status()) {
            return false;
        }

        return switch (expected) {
            case Listing.Auction auction -> current instanceof Listing.Auction live
                    && live.remainingAmount() == auction.remainingAmount();
            case Listing.Bid bid -> current instanceof Listing.Bid live
                    && live.currentPrice() == bid.currentPrice()
                    && Objects.equals(live.currentBidder(), bid.currentBidder());
        };
    }

    // Loading from the database

    private List<Listing> stored() {
        List<Listing> stored = new ArrayList<>();

        for (ListingScope scope : ListingScope.values()) {
            stored.addAll(repository.findAll(ListingQuery.builder(scope, 1).build()));
        }

        return stored;
    }

    private void refresh(String id) {
        repository.find(id).ifPresentOrElse(this::admit, () -> forget(id));
    }

    // takes in a listing as the database holds it, along with its offers
    private void admit(Listing listing) {
        seedLedger(listing);
        apply(listing);
    }

    private void onRemoteInvalidate(String id) {
        Scheduler.runAsync(() -> {
            try {
                refresh(id);
            } catch (Exception ignored) {
                // The next change or resync reads it again
            }
        });
    }

    // Internal indexing

    private synchronized void apply(Listing listing) {
        Listing.Info info = listing.info();
        ListingScope scope = ListingScope.forStatus(info.status());

        Listing previous = byId.put(info.id(), listing);

        if (previous != null) {
            ListingScope previousScope = ListingScope.forStatus(previous.info().status());

            if (previousScope != scope) {
                unlink(previous, previousScope);
                link(listing, scope);
                versions.get(previousScope).incrementAndGet();
            }
        } else {
            link(listing, scope);
        }

        idsBySeller.computeIfAbsent(
                info.seller(),
                k -> ConcurrentHashMap.newKeySet()
        ).add(info.id());

        versions.get(scope).incrementAndGet();
    }

    private synchronized void forget(String id) {
        Listing removed = byId.remove(id);

        if (removed == null) {
            return;
        }

        ListingScope scope = ListingScope.forStatus(removed.info().status());
        unlink(removed, scope);

        Set<String> sellerIds = idsBySeller.get(removed.info().seller());

        if (sellerIds != null) {
            sellerIds.remove(id);
        }

        ledgers.remove(id);
        versions.get(scope).incrementAndGet();
    }

    private void link(Listing listing,
                      ListingScope scope) {
        idsByScope.get(scope).add(listing.info().id());

        UUID owner = ownerFor(listing, scope);
        if (owner != null) {
            idsByOwner.get(scope).computeIfAbsent(
                    owner,
                    k -> ConcurrentHashMap.newKeySet()
            ).add(listing.info().id());
        }
    }

    private void unlink(Listing listing,
                        ListingScope scope) {
        idsByScope.get(scope).remove(listing.info().id());

        UUID owner = ownerFor(listing, scope);
        if (owner != null) {
            Set<String> owned = idsByOwner.get(scope).get(owner);

            if (owned != null) {
                owned.remove(listing.info().id());
            }
        }
    }

    private static @Nullable UUID ownerFor(Listing listing,
                                           ListingScope scope) {
        return switch (scope.ownerRole()) {
            case SELLER -> listing.info().seller();
            case CURRENT_BIDDER -> listing instanceof Listing.Bid bid ? bid.currentBidder() : null;
        };
    }

    private void recordOffer(String listingId,
                             UUID bidder,
                             double offer) {
        ledgers.computeIfAbsent(listingId, k -> new ConcurrentHashMap<>()).merge(
                bidder,
                new BidEntry(bidder, offer, 1),
                (previous, first) -> new BidEntry(
                        bidder,
                        offer,
                        previous.totalOffers() + 1
                )
        );
    }

    private void seedLedger(Listing listing) {
        if (!(listing instanceof Listing.Bid bid) || bid.totalBidders() <= 0) {
            return;
        }

        Map<UUID, BidEntry> ledger = new ConcurrentHashMap<>();

        for (BidEntry entry : repository.bidEntries(
                bid.info().id(),
                1,
                bid.totalBidders()
        ).items()) {
            ledger.put(entry.bidder(), entry);
        }

        ledgers.put(bid.info().id(), ledger);
    }

    // Querying

    private List<Listing> matching(ListingQuery query) {
        List<Listing> result = new ArrayList<>();

        for (Listing listing : orderedCandidates(query)) {
            if (matches(listing, query)) {
                result.add(listing);
            }
        }

        return result;
    }

    private List<Listing> orderedCandidates(ListingQuery query) {
        Set<ListingScope> scopes = query.scopes();

        if (scopes.size() == 1) {
            return ordered(scopes.iterator().next(), query);
        }

        List<Listing> merged = new ArrayList<>();

        for (ListingScope scope : scopes) {
            merged.addAll(ordered(scope, query));
        }

        return merged;
    }

    private List<Listing> ordered(ListingScope scope,
                                  ListingQuery query) {
        if (query.owner() != null) {
            List<Listing> owned = candidatesIn(scope, query.owner());
            owned.sort(comparator(query.sort(), scope));

            return owned;
        }

        return views.get(scope).get(query.sort()).get();
    }

    private List<Listing> rawCandidates(Set<ListingScope> scopes,
                                        @Nullable UUID owner) {
        List<Listing> listings = new ArrayList<>();

        for (ListingScope scope : scopes) {
            listings.addAll(candidatesIn(scope, owner));
        }

        return listings;
    }

    private List<Listing> candidatesIn(ListingScope scope,
                                       @Nullable UUID owner) {
        Set<String> ids = owner != null
                ? idsByOwner.get(scope).getOrDefault(owner, Set.of())
                : idsByScope.get(scope);

        List<Listing> listings = new ArrayList<>(ids.size());

        for (String id : ids) {
            Listing listing = byId.get(id);

            if (listing != null) {
                listings.add(listing);
            }
        }

        return listings;
    }

    private boolean matches(Listing listing,
                            ListingQuery query) {
        Listing.Info info = listing.info();
        ListingScope scope = ListingScope.forStatus(info.status());

        if (!query.scopes().contains(scope)) {
            return false;
        }

        if (query.validAsOf() != null
                && !isValid(
                info,
                scope,
                query.purgeDelaySeconds(scope),
                query.validAsOf()
        )) {
            return false;
        }

        if (query.listingType() != null && listing.type() != query.listingType()) {
            return false;
        }

        if (query.category() != null && !query.category().equals(info.category())) {
            return false;
        }

        if (query.economy() != null && !query.economy().equals(info.economy())) {
            return false;
        }

        String search = query.search();
        return search == null || search.isBlank() || info.searchName().contains(search);
    }

    // Sorted, cached-per-scope views

    private final class SortedView {

        private final ListingScope scope;
        private final ListingSort sort;
        private volatile Snapshot snapshot = Snapshot.EMPTY;

        SortedView(ListingScope scope, ListingSort sort) {
            this.scope = scope;
            this.sort = sort;
        }

        List<Listing> get() {
            long currentVersion = versions.get(scope).get();
            Snapshot current = snapshot;

            if (current.version() == currentVersion) {
                return current.listings();
            }

            synchronized (this) {
                current = snapshot;

                if (current.version() == currentVersion) {
                    return current.listings();
                }

                List<Listing> rebuilt = new ArrayList<>(idsByScope.get(scope).size());

                for (String id : idsByScope.get(scope)) {
                    Listing listing = byId.get(id);

                    if (listing != null) {
                        rebuilt.add(listing);
                    }
                }

                rebuilt.sort(comparator(sort, scope));

                Snapshot fresh = new Snapshot(
                        currentVersion,
                        List.copyOf(rebuilt)
                );

                snapshot = fresh;
                return fresh.listings();
            }
        }
    }

    private record Snapshot(long version,
                            List<Listing> listings) {
        static final Snapshot EMPTY = new Snapshot(-1, List.of());
    }

    private static Comparator<Listing> comparator(ListingSort sort,
                                                  ListingScope scope) {
        Comparator<Listing> primary = switch (sort) {
            case NEWEST, OLDEST -> Comparator.comparing(listing -> chronoKey(listing, scope));
            case PRICE_HIGH, PRICE_LOW -> Comparator.comparingDouble(ListingCache::sortPrice);
            case ALPHABETICAL -> Comparator.comparing(listing -> listing.info().searchName());
            case AMOUNT -> Comparator.comparingInt(listing -> listing.info().amount());
        };

        Comparator<Listing> withTieBreak = primary.thenComparing(
                listing -> listing.info().id()
        );

        return sort.ascending() ? withTieBreak : withTieBreak.reversed();
    }

    private static Instant chronoKey(Listing listing,
                                     ListingScope scope) {
        Listing.Info info = listing.info();

        if (scope == ListingScope.ACTIVE) {
            return info.createdAt();
        }

        return info.endedAt() != null ? info.endedAt() : info.createdAt();
    }

    private static double sortPrice(Listing listing) {
        return switch (listing) {
            case Listing.Auction auction -> auction.price();
            case Listing.Bid bid -> bid.currentPrice();
        };
    }

    // Record reconstruction

    @SuppressWarnings("unchecked")
    private static <T extends Listing> T withStatus(T listing,
                                                    ListingStatus status,
                                                    Instant endedAt) {
        Listing.Info info = listing.info();

        Listing.Info updated = new Listing.Info(
                info.id(),
                info.seller(),
                info.item(),
                info.amount(),
                info.economy(),
                info.fee(),
                info.tax(),
                info.taxRate(),
                info.category(),
                info.searchName(),
                info.createdAt(),
                info.expiresAt(),
                endedAt,
                status
        );

        return (T) rebuild(listing, updated);
    }

    private static Listing withMetadata(Listing listing,
                                        ListingMetadataResolver.Metadata metadata) {
        Listing.Info info = listing.info();

        Listing.Info updated = new Listing.Info(
                info.id(),
                info.seller(),
                info.item(),
                info.amount(),
                info.economy(),
                info.fee(),
                info.tax(),
                info.taxRate(),
                metadata.category(),
                metadata.searchName(),
                info.createdAt(),
                info.expiresAt(),
                info.endedAt(),
                info.status()
        );

        return rebuild(listing, updated);
    }

    private static Listing.Info withExpiry(Listing.Info info,
                                           Instant expiresAt) {
        if (info.expiresAt().equals(expiresAt)) {
            return info;
        }

        return new Listing.Info(
                info.id(),
                info.seller(),
                info.item(),
                info.amount(),
                info.economy(),
                info.fee(),
                info.tax(),
                info.taxRate(),
                info.category(),
                info.searchName(),
                info.createdAt(),
                expiresAt,
                info.endedAt(),
                info.status()
        );
    }

    private static Listing rebuild(Listing original,
                                   Listing.Info newInfo) {
        return switch (original) {
            case Listing.Auction auction -> new Listing.Auction(
                    newInfo,
                    auction.price(),
                    auction.remainingAmount()
            );

            case Listing.Bid bid -> new Listing.Bid(
                    newInfo,
                    bid.startingPrice(),
                    bid.currentPrice(),
                    bid.currentBidder(),
                    bid.totalBidders(),
                    bid.remindersShown()
            );
        };
    }
}