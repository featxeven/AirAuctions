ALTER TABLE {prefix}history ADD COLUMN bidders TEXT;

UPDATE {prefix}history SET bidders = (
    SELECT group_concat(b.bidder || ',' || b.offer || ',' || b.total_offers, '|')
    FROM {prefix}bid_entries b WHERE b.listing_id = {prefix}history.listing_id
    ) WHERE listing_type = 'BID';