package com.ftxeven.airauctions.database.repository.sql;

import com.ftxeven.airauctions.model.BidEntry;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

// The shape of one ledger row, shared by bid_entries (live) and history_bid_entries (settled)
final class SqlBidEntries {

    private SqlBidEntries() {}

    // Expects the bidder, offer and total_offers columns in the current row
    static BidEntry read(ResultSet rs) throws SQLException {
        return new BidEntry(
                UUID.fromString(rs.getString("bidder")),
                rs.getDouble("offer"),
                rs.getInt("total_offers")
        );
    }
}