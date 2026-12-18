package com.ftxeven.airauctions.database.repository.mongo;

import com.ftxeven.airauctions.model.BidEntry;
import org.bson.Document;

import java.util.List;
import java.util.UUID;

// The shape of the ledger embedded in a listing document and in a history document
final class MongoBidEntries {

    // The field holding the ledger, in both collections
    static final String FIELD = "bidEntries";

    private MongoBidEntries() {
    }

    static Document toDocument(BidEntry entry) {
        return new Document(
                "bidder",
                entry.bidder().toString()
        ).append(
                "offer",
                entry.offer()
        ).append(
                "totalOffers",
                entry.totalOffers()
        );
    }

    static List<Document> toDocuments(List<BidEntry> entries) {
        return entries.stream()
                .map(MongoBidEntries::toDocument)
                .toList();
    }

    static BidEntry fromDocument(Document doc) {
        return new BidEntry(
                UUID.fromString(doc.getString("bidder")),
                doc.getDouble("offer"),
                doc.getInteger("totalOffers")
        );
    }

    // The ledger as stored
    static List<BidEntry> entries(Document doc) {
        return doc.getList(FIELD, Document.class, List.of()).stream()
                .map(MongoBidEntries::fromDocument)
                .toList();
    }

    // The ledger, highest offer first
    static List<BidEntry> ranked(Document doc) {
        return entries(doc).stream()
                .sorted(BidEntry.HIGHEST_FIRST)
                .toList();
    }
}