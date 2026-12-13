CREATE TABLE IF NOT EXISTS {prefix}history_bid_entries (
    entry_id BIGINT NOT NULL,
    bidder VARCHAR(36) NOT NULL,
    offer DOUBLE NOT NULL,
    total_offers INT NOT NULL,
    PRIMARY KEY (entry_id, bidder),
    INDEX idx_history_bid_entries_offer (entry_id, offer DESC),
    FOREIGN KEY (entry_id) REFERENCES {prefix}history (entry_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO {prefix}history_bid_entries (entry_id, bidder, offer, total_offers)
SELECT h.entry_id, b.bidder, b.offer, b.total_offers
FROM {prefix}history h
JOIN {prefix}bid_entries b ON b.listing_id = h.listing_id
WHERE h.listing_type = 'BID';