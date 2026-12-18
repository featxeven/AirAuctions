package com.ftxeven.airauctions.database.cache;

import com.ftxeven.airauctions.database.query.FacetCounts;
import com.ftxeven.airauctions.database.query.HistoryQuery;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.HistoryEntry;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public final class HistoryCache {

    private static final Duration QUERY_TTL = Duration.ofSeconds(2);
    private static final int MAX_CACHED_QUERIES = 500;

    private static final Duration ENTRY_TTL = Duration.ofSeconds(30);
    private static final int MAX_CACHED_ENTRIES = 200;

    private final TtlCache<HistoryQuery, PageResult<HistoryEntry>> pages =
            new TtlCache<>(QUERY_TTL, MAX_CACHED_QUERIES);

    private final TtlCache<HistoryQuery, FacetCounts> facets =
            new TtlCache<>(QUERY_TTL, MAX_CACHED_QUERIES);

    private final TtlCache<EntryKey, HistoryEntry> entries =
            new TtlCache<>(ENTRY_TTL, MAX_CACHED_ENTRIES);

    private final TtlCache<EntryKey, List<BidEntry>> ledgers =
            new TtlCache<>(ENTRY_TTL, MAX_CACHED_ENTRIES);

    public PageResult<HistoryEntry> queryPage(HistoryQuery query,
                                              Supplier<PageResult<HistoryEntry>> loader) {
        return pages.resolve(query, loader);
    }

    public FacetCounts queryFacets(HistoryQuery query,
                                   Supplier<FacetCounts> loader) {
        return facets.resolve(query, loader);
    }

    public Optional<HistoryEntry> entry(String listingId,
                                        Instant completedAt,
                                        Supplier<Optional<HistoryEntry>> loader) {
        EntryKey key = new EntryKey(listingId, completedAt);

        Optional<HistoryEntry> cached = entries.get(key);
        if (cached.isPresent()) {
            return cached;
        }

        Optional<HistoryEntry> loaded = loader.get();
        loaded.ifPresent(found -> entries.put(key, found));

        return loaded;
    }

    public List<BidEntry> ledger(String listingId,
                                 Instant completedAt,
                                 Supplier<List<BidEntry>> loader) {
        return ledgers.resolve(
                new EntryKey(listingId, completedAt),
                loader
        );
    }

    public void invalidateAll() {
        pages.clear();
        facets.clear();
        entries.clear();
        ledgers.clear();
    }

    private record EntryKey(String listingId,
                            Instant completedAt) {}
}