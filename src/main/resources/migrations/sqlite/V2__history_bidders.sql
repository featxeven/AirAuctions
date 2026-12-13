CREATE TABLE {prefix}history_bid_entries (
    entry_id INTEGER NOT NULL REFERENCES {prefix}history (entry_id) ON DELETE CASCADE,
    bidder TEXT NOT NULL,
    offer REAL NOT NULL,
    total_offers INTEGER NOT NULL,
    PRIMARY KEY (entry_id, bidder)
    );

CREATE INDEX idx_{prefix}history_bid_entries_offer ON {prefix}history_bid_entries (entry_id, offer DESC);

INSERT INTO {prefix}history_bid_entries (entry_id, bidder, offer, total_offers)
SELECT h.entry_id, b.bidder, b.offer, b.total_offers
FROM {prefix}history h
JOIN {prefix}bid_entries b ON b.listing_id = h.listing_id
WHERE h.listing_type = 'BID';