package com.ftxeven.airauctions.service.listing;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.cache.WriteBehind;
import com.ftxeven.airauctions.database.DatabaseManager;
import com.ftxeven.airauctions.database.cache.CacheManager;
import com.ftxeven.airauctions.database.cache.HistoryCache;
import com.ftxeven.airauctions.database.query.FacetCounts;
import com.ftxeven.airauctions.database.query.HistoryQuery;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.database.query.TransactionKind;
import com.ftxeven.airauctions.database.repository.ListingMetadataResolver;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.HistoryEntry;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class HistoryService {

    private final DatabaseManager database;
    private final HistoryCache cache;
    private final WriteBehind writes;
    private final ConfigManager configs;

    public HistoryService(DatabaseManager database,
                          CacheManager cacheManager,
                          ConfigManager configs) {
        this.database = database;
        this.cache = cacheManager.history();
        this.writes = cacheManager.writes();
        this.configs = configs;
    }

    public PageResult<HistoryEntry> query(HistoryQuery query) {
        return cache.queryPage(query, () -> database.history().query(query));
    }

    public FacetCounts facets(HistoryQuery query) {
        return cache.queryFacets(query, () -> database.history().facets(query));
    }

    public Optional<HistoryEntry> find(String listingId,
                                       Instant completedAt) {
        return cache.entry(listingId, completedAt, () -> database.history().find(listingId, completedAt));
    }

    // the final ledger of a concluded bid, highest offer first
    public PageResult<BidEntry> bidEntries(HistoryEntry.Bid entry,
                                           int page,
                                           int pageSize) {
        HistoryEntry.Info info = entry.info();
        List<BidEntry> ledger = cache.ledger(
                info.id(),
                info.completedAt(),
                () -> database.history().bidEntries(info.id(), info.completedAt()));
        return PageResult.of(ledger, page, pageSize);
    }

    public void record(HistoryEntry.Auction auction) {
        persist(auction.info(), () -> database.history().append(auction));
    }

    // a bid is only ever recorded together with its ledger
    public void record(HistoryEntry.Bid bid,
                       List<BidEntry> bidEntries) {
        persist(bid.info(), () -> database.history().append(bid, bidEntries));
    }

    private void persist(HistoryEntry.Info info,
                         Runnable append) {
        writes.append(() -> {
            append.run();
            cache.invalidateAll();
        });

        int maxHistory = configs.main().listings().maxHistory();
        if (maxHistory > 0) {
            writes.append(() -> {
                database.history().trim(info.seller(), maxHistory);
                if (!info.buyer().equals(info.seller())) {
                    database.history().trim(info.buyer(), maxHistory);
                }

                cache.invalidateAll();
            });
        }
    }

    public Map<String, Double> spent(UUID player,
                                     @Nullable Instant since) {
        return database.history().sumForPlayer(player, TransactionKind.SPENT, since);
    }

    public Map<String, Double> earned(UUID player,
                                      @Nullable Instant since) {
        return database.history().sumForPlayer(player, TransactionKind.EARNED, since);
    }

    public Map<String, Double> volume(@Nullable Instant since) {
        return database.history().sumGlobalVolume(since);
    }

    public int resyncMetadata(ListingMetadataResolver resolver) {
        int updated = database.history().resyncMetadata(resolver);
        if (updated > 0) {
            cache.invalidateAll();
        }

        return updated;
    }

    public int deleteBySeller(Collection<UUID> sellers) {
        int removed = database.history().deleteBySeller(sellers);
        if (removed > 0) {
            cache.invalidateAll();
        }

        return removed;
    }
}