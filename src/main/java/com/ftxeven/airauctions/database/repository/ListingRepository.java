package com.ftxeven.airauctions.database.repository;

import com.ftxeven.airauctions.database.query.FacetCounts;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.model.BidEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ListingRepository {

    Optional<Listing> find(String id);

    PageResult<Listing> query(ListingQuery query);

    // every matching listing, ignoring page/pageSize
    List<Listing> findAll(ListingQuery query);

    // ids only
    List<String> findRecentIds(int limit);

    FacetCounts facets(ListingQuery query);

    // equivalent to findAll(ListingQuery.owned(owner, scope)).size(), without materializing the list
    int count(ListingQuery query);

    int countBySeller(Collection<UUID> sellers);

    Listing create(Listing listing);

    // Changes apply only while the stored listing is still in the state of 'expected': its status, and the stock
    // left (auctions) or the leading offer (bids). False when it has moved on or is gone

    // writes the status, end time and stock of 'next'
    boolean update(Listing expected,
                   Listing next);

    boolean placeBid(Listing.Bid expected,
                     UUID bidder,
                     double offer,
                     Instant newExpiresAt);

    boolean delete(Listing expected);

    PageResult<BidEntry> bidEntries(String id,
                                    int page,
                                    int pageSize);

    Optional<BidEntry> bidEntry(String id,
                                UUID bidder);

    // bumps how many times the won-bid reminder has been shown for this bid
    void incrementBidReminders(String id);

    int deleteBySeller(Collection<UUID> sellers);

    // ACTIVE listings whose expiresAt is already past
    List<Listing.Info> findDueToExpire(Instant now);

    // EXPIRED/ENDED listings whose endedAt is past cutoff
    List<Listing.Info> findDueToPurge(ListingScope scope,
                                      Instant cutoff);

    int resyncMetadata(ListingMetadataResolver resolver);
}