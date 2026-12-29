package com.ftxeven.airauctions.database.repository.mongo;

import com.ftxeven.airauctions.database.id.ListingIdGenerator;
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
import com.ftxeven.airauctions.core.util.ItemSerializer;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.*;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.Binary;

import java.time.Instant;
import java.util.*;

import static com.mongodb.client.model.Filters.eq;

public final class MongoListingRepository implements ListingRepository {

    private final MongoCollection<Document> listings;
    private final ListingIdGenerator listingIdGenerator;

    public MongoListingRepository(MongoDatabase database,
                                  ListingIdGenerator listingIdGenerator,
                                  String tablePrefix) {
        this.listings = database.getCollection(tablePrefix + "listings");
        this.listingIdGenerator = listingIdGenerator;
    }

    @Override
    public Optional<Listing> find(String id) {
        Document doc = listings.find(eq("_id", id)).first();
        return doc != null ? Optional.of(mapListing(doc)) : Optional.empty();
    }

    @Override
    public List<String> findRecentIds(int limit) {
        List<String> ids = new ArrayList<>();

        for (Document doc : listings.find()
                .projection(Projections.include("_id"))
                .sort(Sorts.descending("createdAt"))
                .limit(limit)) {
            ids.add(doc.getString("_id"));
        }

        return ids;
    }

    @Override
    public PageResult<Listing> query(ListingQuery query) {
        Bson filter = buildFilter(query);
        long total = MongoAggregates.countDocuments(listings, filter);

        if (total == 0) {
            return PageResult.empty(query.page());
        }

        int totalPages = Math.max(1, (int) Math.ceil(total / (double) query.pageSize()));
        int page = Math.min(query.page(), totalPages);

        List<Listing> items = new ArrayList<>();

        for (Document doc : listings.find(filter)
                .sort(buildSort(query.sort(), query.scope()))
                .skip((page - 1) * query.pageSize())
                .limit(query.pageSize())) {
            items.add(mapListing(doc));
        }

        return new PageResult<>(items, page, totalPages, total);
    }

    @Override
    public List<Listing> findAll(ListingQuery query) {
        Bson filter = buildFilter(query);
        List<Listing> items = new ArrayList<>();

        for (Document doc : listings.find(filter)
                .sort(buildSort(query.sort(), query.scope()))) {
            items.add(mapListing(doc));
        }

        return items;
    }

    @Override
    public FacetCounts facets(ListingQuery query) {
        Map<String, Long> byCategory = MongoAggregates.countBy(
                listings,
                "category",
                buildFilter(query.withoutCategory())
        );

        Map<String, Long> byEconomy = MongoAggregates.countBy(
                listings,
                "economy",
                buildFilter(query.withoutEconomy())
        );

        Map<String, Long> byListingType = MongoAggregates.countBy(
                listings,
                "listingType",
                buildFilter(query.withoutListingType())
        );

        return FacetCounts.of(byCategory, byEconomy, byListingType);
    }

    @Override
    public int count(ListingQuery query) {
        return (int) MongoAggregates.countDocuments(
                listings,
                buildFilter(query)
        );
    }

    @Override
    public int countBySeller(Collection<UUID> sellers) {
        if (sellers.isEmpty()) {
            return 0;
        }

        List<String> ids = sellers.stream()
                .map(UUID::toString)
                .toList();

        return (int) listings.countDocuments(Filters.in("seller", ids));
    }

    @Override
    public Listing create(Listing listing) {
        String id = listingIdGenerator.next();
        Instant createdAt = Instant.now();
        Listing.Info info = listing.info();

        Document doc = new Document("_id", id)
                .append("listingType", listing.type().name())
                .append("status", info.status().name())
                .append("seller", info.seller().toString())
                .append("item", new Binary(ItemSerializer.serialize(info.item())))
                .append("amount", info.amount())
                .append("economy", info.economy())
                .append("fee", info.fee())
                .append("tax", info.tax())
                .append("taxRate", info.taxRate())
                .append("category", info.category())
                .append("searchName", info.searchName())
                .append("createdAt", Date.from(createdAt))
                .append("expiresAt", Date.from(info.expiresAt()))
                .append("endedAt", info.endedAt() != null ? Date.from(info.endedAt()) : null)
                .append("bidEntries", List.of());

        switch (listing) {
            case Listing.Auction auction -> doc.append("price", auction.price())
                    .append("remainingAmount", auction.remainingAmount())
                    .append("currentPrice", null)
                    .append("currentBidder", null)
                    .append("totalBidders", 0)
                    .append("remindersShown", 0)
                    .append("sortPrice", auction.price());

            case Listing.Bid bid -> doc.append("price", bid.startingPrice())
                    .append("remainingAmount", null)
                    .append("currentPrice", bid.currentPrice())
                    .append("currentBidder", bid.currentBidder() != null
                            ? bid.currentBidder().toString()
                            : null)
                    .append("totalBidders", bid.totalBidders())
                    .append("remindersShown", bid.remindersShown())
                    .append("sortPrice", bid.currentPrice());
        }

        listings.insertOne(doc);
        return Listing.withGeneratedId(listing, id, createdAt);
    }

    @Override
    public boolean update(Listing expected,
                          Listing next) {
        Instant endedAt = next.info().endedAt();

        Bson update = Updates.combine(
                Updates.set("status", next.info().status().name()),
                Updates.set("endedAt", endedAt != null ? Date.from(endedAt) : null),
                Updates.set("remainingAmount", next instanceof Listing.Auction auction
                        ? auction.remainingAmount()
                        : null)
        );

        return listings.updateOne(stateOf(expected), update).getMatchedCount() > 0;
    }

    @Override
    public boolean placeBid(Listing.Bid expected,
                            UUID bidder,
                            double offer,
                            Instant newExpiresAt) {
        String bidderId = bidder.toString();
        Bson state = stateOf(expected);

        Bson price = Updates.combine(
                Updates.set("currentPrice", offer),
                Updates.set("sortPrice", offer),
                Updates.set("currentBidder", bidderId),
                Updates.set("expiresAt", Date.from(newExpiresAt))
        );

        // the price and the ledger live in one document, so each of these is a single atomic write
        boolean returning = listings.updateOne(
                Filters.and(state, Filters.elemMatch("bidEntries", eq("bidder", bidderId))),
                Updates.combine(
                        price,
                        Updates.set("bidEntries.$.offer", offer),
                        Updates.inc("bidEntries.$.totalOffers", 1)
                )
        ).getMatchedCount() > 0;

        if (returning) {
            return true;
        }

        return listings.updateOne(
                Filters.and(state, Filters.ne("bidEntries.bidder", bidderId)),
                Updates.combine(
                        price,
                        Updates.push("bidEntries", MongoBidEntries.toDocument(new BidEntry(bidder, offer, 1))),
                        Updates.inc("totalBidders", 1)
                )
        ).getMatchedCount() > 0;
    }

    @Override
    public boolean delete(Listing expected) {
        return listings.deleteOne(stateOf(expected)).getDeletedCount() > 0;
    }

    @Override
    public PageResult<BidEntry> bidEntries(String id,
                                           int page,
                                           int pageSize) {
        Document doc = listings.find(eq("_id", id))
                .projection(Projections.include(MongoBidEntries.FIELD))
                .first();

        List<BidEntry> sorted = doc != null ? MongoBidEntries.ranked(doc) : List.of();

        long total = sorted.size();
        if (total == 0) {
            return PageResult.empty(page);
        }

        int totalPages = Math.max(1, (int) Math.ceil(total / (double) pageSize));
        int safePage = Math.clamp(page, 1, totalPages);
        int from = (safePage - 1) * pageSize;
        int to = Math.min(from + pageSize, sorted.size());

        return new PageResult<>(
                sorted.subList(from, to),
                safePage,
                totalPages,
                total
        );
    }

    @Override
    public Optional<BidEntry> bidEntry(String id,
                                       UUID bidder) {
        Document doc = listings.find(eq("_id", id))
                .projection(Projections.include(MongoBidEntries.FIELD))
                .first();

        if (doc == null) {
            return Optional.empty();
        }

        return MongoBidEntries.entries(doc).stream()
                .filter(entry -> entry.bidder().equals(bidder))
                .findFirst();
    }

    @Override
    public void incrementBidReminders(String id) {
        listings.updateOne(
                eq("_id", id),
                Updates.inc("remindersShown", 1)
        );
    }

    @Override
    public int deleteBySeller(Collection<UUID> sellers) {
        if (sellers.isEmpty()) {
            return 0;
        }

        List<String> ids = sellers.stream()
                .map(UUID::toString)
                .toList();

        return (int) listings.deleteMany(Filters.in("seller", ids)).getDeletedCount();
    }

    @Override
    public List<Listing.Info> findDueToExpire(Instant now) {
        Bson filter = Filters.and(
                eq("status", "ACTIVE"),
                Filters.lte("expiresAt", Date.from(now))
        );

        List<Listing.Info> due = new ArrayList<>();

        for (Document doc : listings.find(filter)) {
            due.add(mapInfo(doc));
        }

        return due;
    }

    @Override
    public List<Listing.Info> findDueToPurge(ListingScope scope,
                                             Instant cutoff) {
        Bson filter = Filters.and(
                Filters.in("status", statusNames(scope)),
                Filters.lte("endedAt", Date.from(cutoff))
        );

        List<Listing.Info> due = new ArrayList<>();

        for (Document doc : listings.find(filter)) {
            due.add(mapInfo(doc));
        }

        return due;
    }

    @Override
    public int resyncMetadata(ListingMetadataResolver resolver) {
        return MongoMetadataResync.run(listings, resolver);
    }

    // Query building

    private Bson buildFilter(ListingQuery query) {
        ListingScope scope = query.scope();

        String ownerField = scope.ownerRole() == ListingScope.OwnerRole.CURRENT_BIDDER
                ? "currentBidder"
                : "seller";

        BsonFilter filter = new BsonFilter()
                .in("status", statusNames(scope))
                .eq(ownerField, query.owner() != null ? query.owner().toString() : null)
                .eq("listingType", query.listingType() != null ? query.listingType().name() : null)
                .eq("category", query.category())
                .eq("economy", query.economy())
                .like("searchName", query.search());

        applyValidityBound(filter, query, scope);
        return filter.build();
    }

    private void applyValidityBound(BsonFilter filter,
                                    ListingQuery query,
                                    ListingScope scope) {
        Instant asOf = query.validAsOf();
        if (asOf == null) {
            return;
        }

        int purgeDelay = query.purgeDelaySeconds(scope);

        if (scope == ListingScope.ACTIVE) {
            filter.gt("expiresAt", Date.from(asOf));
        } else if (purgeDelay >= 0) {
            filter.gt("endedAt", Date.from(asOf.minusSeconds(purgeDelay)));
        }
    }

    private List<String> statusNames(ListingScope scope) {
        return scope.statuses().stream()
                .map(Enum::name)
                .toList();
    }

    private Bson buildSort(ListingSort sort,
                           ListingScope scope) {
        String field = switch (sort) {
            case NEWEST, OLDEST -> scope == ListingScope.ACTIVE ? "createdAt" : "endedAt";
            case PRICE_HIGH, PRICE_LOW -> "sortPrice";
            case ALPHABETICAL -> "searchName";
            case AMOUNT -> "amount";
        };

        return sort.ascending()
                ? Sorts.ascending(field)
                : Sorts.descending(field);
    }

    // Changes

    // the document as 'listing' saw it. Stock only falls and offers only rise, so a match means nothing happened since
    private static Bson stateOf(Listing listing) {
        Bson identity = Filters.and(
                eq("_id", listing.info().id()),
                eq("status", listing.info().status().name())
        );

        return switch (listing) {
            case Listing.Auction auction -> Filters.and(
                    identity,
                    eq("remainingAmount", auction.remainingAmount()));
            case Listing.Bid bid -> Filters.and(
                    identity,
                    eq("currentPrice", bid.currentPrice()),
                    eq("currentBidder", bid.currentBidder() != null ? bid.currentBidder().toString() : null));
        };
    }

    // Row mapping

    private Listing mapListing(Document doc) {
        Listing.Info info = mapInfo(doc);
        double price = doc.getDouble("price");

        if ("AUCTION".equals(doc.getString("listingType"))) {
            return new Listing.Auction(
                    info,
                    price,
                    doc.getInteger("remainingAmount")
            );
        }

        Double currentPrice = doc.getDouble("currentPrice");
        String bidderRaw = doc.getString("currentBidder");
        UUID currentBidder = bidderRaw != null ? UUID.fromString(bidderRaw) : null;

        return new Listing.Bid(
                info,
                price,
                currentPrice != null ? currentPrice : price,
                currentBidder,
                doc.getInteger("totalBidders"),
                doc.getInteger("remindersShown")
        );
    }

    private Listing.Info mapInfo(Document doc) {
        Binary item = doc.get("item", Binary.class);
        Date endedAt = doc.getDate("endedAt");

        return new Listing.Info(
                doc.getString("_id"),
                UUID.fromString(doc.getString("seller")),
                ItemSerializer.deserialize(item.getData()),
                doc.getInteger("amount"),
                doc.getString("economy"),
                doc.getDouble("fee"),
                doc.getDouble("tax"),
                doc.getDouble("taxRate"),
                doc.getString("category"),
                doc.getString("searchName"),
                doc.getDate("createdAt").toInstant(),
                doc.getDate("expiresAt").toInstant(),
                endedAt != null ? endedAt.toInstant() : null,
                ListingStatus.valueOf(doc.getString("status"))
        );
    }
}