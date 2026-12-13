ALTER TABLE {prefix}history ADD COLUMN bidders MEDIUMTEXT;

SET SESSION group_concat_max_len = 16777215;

UPDATE {prefix}history h SET h.bidders = (
    SELECT GROUP_CONCAT(CONCAT_WS(',', b.bidder, b.offer, b.total_offers) SEPARATOR '|')
    FROM {prefix}bid_entries b WHERE b.listing_id = h.listing_id
    ) WHERE h.listing_type = 'BID';