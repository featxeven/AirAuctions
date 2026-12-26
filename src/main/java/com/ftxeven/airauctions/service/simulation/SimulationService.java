package com.ftxeven.airauctions.service.simulation;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.model.ListingStatus;
import com.ftxeven.airauctions.permission.NullPermissible;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.HistoryService;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.listing.workflow.AuctionService;
import com.ftxeven.airauctions.service.listing.workflow.BidService;
import com.ftxeven.airauctions.service.listing.workflow.CreationService;
import com.ftxeven.airauctions.service.player.PlayerService;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.UUID;

public final class SimulationService {

    private static final int MIN_POOL = 20;
    private static final int MAX_POOL = 300;
    private static final int HISTORY_WINDOW_SECONDS = 60 * 60 * 24 * 14; // 2 weeks
    private static final double FRESH_RATIO = 0.6;
    private static final double PRICE_FLOOR = 100;
    private static final double PRICE_CEILING = 10_000_000;
    private static final double MAX_RAISE_RATIO = 0.15;
    private static final int NO_SLOT = -1;

    private final ConfigManager configs;
    private final ListingService listings;
    private final HistoryService history;
    private final EconomyService economy;
    private final PlayerService players;
    private final AuctionService auctions;
    private final BidService bids;
    private final CreationService creation;
    private final PlayerPool playerPool;
    private final ItemPool itemPool;

    public SimulationService(ConfigManager configs,
                             ListingService listings,
                             HistoryService history,
                             EconomyService economy,
                             PlayerService players,
                             AuctionService auctions,
                             BidService bids,
                             CreationService creation) {
        this.configs = configs;
        this.listings = listings;
        this.history = history;
        this.economy = economy;
        this.players = players;
        this.auctions = auctions;
        this.bids = bids;
        this.creation = creation;
        this.playerPool = new PlayerPool(players);
        this.itemPool = new ItemPool(configs);
    }

    // Generation

    public Result generate(GenerateOptions options,
                           ProgressListener progress) {
        List<EconomyProvider> providers = economy.providers();

        if (providers.isEmpty()) {
            return new Result(0, 0, 0, 0, options.seed());
        }

        Random random = new Random(options.seed());
        List<UUID> pool = playerPool.ensure(options.playerPoolSize() > 0
                ? options.playerPoolSize()
                : Math.clamp(options.count() / 8, MIN_POOL, MAX_POOL));

        int auctionsCreated = 0, bidsCreated = 0, purchases = 0;
        int reportEvery = Math.max(1, options.count() / 100);

        for (int i = 0; i < options.count(); i++) {
            EconomyProvider provider = providers.get(random.nextInt(providers.size()));
            UUID seller = pool.get(random.nextInt(pool.size()));
            ItemStack item = itemPool.random(random);
            int amount = randomAmount(item, random);
            boolean fresh = random.nextDouble() < FRESH_RATIO;
            boolean asBid = switch (options.mix()) {
                case AUCTIONS -> false;
                case BIDS -> true;
                case MIXED -> random.nextBoolean();
            };

            if (asBid) {
                createBid(seller, item, amount, provider, fresh, pool, random);
                bidsCreated++;
            } else {
                // counts purchases, not the units bought
                if (createAuction(seller, item, amount, provider, fresh, pool, random)) {
                    purchases++;
                }

                auctionsCreated++;
            }

            if (progress != null && ((i + 1) % reportEvery == 0 || i + 1 == options.count())) {
                progress.onProgress(i + 1, options.count());
            }
        }

        return new Result(auctionsCreated, bidsCreated, purchases, pool.size(), options.seed());
    }

    // Clearing and status

    public int clear() {
        List<UUID> synthetic = players.findByNamePrefix(PlayerPool.NAME_PREFIX);

        if (synthetic.isEmpty()) {
            return 0;
        }

        int removed = listings.deleteBySeller(synthetic);
        history.deleteBySeller(synthetic);

        return removed;
    }

    public Status status() {
        List<UUID> synthetic = players.findByNamePrefix(PlayerPool.NAME_PREFIX);
        int tracked = synthetic.isEmpty() ? 0 : listings.countBySeller(synthetic);

        return new Status(tracked, synthetic.size(), economy.providers().size());
    }

    // Internals

    // charges are stored for display and settlement, never collected
    private Listing store(UUID seller,
                          ListingDraft draft,
                          EconomyProvider provider,
                          Instant createdAt,
                          Instant expiresAt) {
        return listings.create(creation.assemble(
                NullPermissible.INSTANCE, seller, draft, provider, createdAt, expiresAt));
    }

    // true when something was bought from it
    private boolean createAuction(UUID seller,
                                  ItemStack item,
                                  int amount,
                                  EconomyProvider provider,
                                  boolean fresh,
                                  List<UUID> pool,
                                  Random random) {
        double lifetime = configs.main().auctions().lifetime();
        Instant createdAt = randomCreatedAt(fresh, lifetime, random);
        Instant expiresAt = lifetime < 0 ? Listing.NEVER_EXPIRES : createdAt.plusSeconds((long) lifetime);
        ListingDraft draft = ListingDraft.auction(
                item, NO_SLOT, amount, randomPrice(random, provider), provider.id());

        Listing.Auction auction = (Listing.Auction) store(seller, draft, provider, createdAt, expiresAt);

        if (expiresAt.isAfter(Instant.now()) && random.nextInt(3) == 0) {
            return simulatePurchase(auction, pool.get(random.nextInt(pool.size())), provider, random);
        }

        if (random.nextInt(20) == 0) {
            listings.transition(auction.info().id(), ListingStatus.CANCELLED);
        }

        return false;
    }

    private boolean simulatePurchase(Listing.Auction auction,
                                     UUID buyer,
                                     EconomyProvider provider,
                                     Random random) {
        Listing.Info info = auction.info();

        if (buyer.equals(info.seller())) {
            return false;
        }

        int amount = 1 + random.nextInt(auction.remainingAmount());
        AuctionService.Quote quote = auctions.quote(auction, amount, provider);

        if (listings.reduceStock(info.id(), amount).isEmpty()) {
            return false;
        }

        auctions.recordSale(info, buyer, amount, quote);
        return true;
    }

    private void createBid(UUID seller,
                           ItemStack item,
                           int amount,
                           EconomyProvider provider,
                           boolean fresh,
                           List<UUID> pool,
                           Random random) {
        int min = configs.main().bids().minDuration();
        int max = configs.main().bids().maxDuration();
        int duration = min + random.nextInt(Math.max(1, max - min));
        Instant createdAt = randomCreatedAt(fresh, duration, random);
        Instant expiresAt = createdAt.plusSeconds(duration);
        ListingDraft draft = ListingDraft.bid(
                item, NO_SLOT, amount, duration, randomPrice(random, provider), provider.id());

        String id = store(seller, draft, provider, createdAt, expiresAt).info().id();
        int rounds = random.nextInt(6);

        for (int i = 0; i < rounds; i++) {
            Listing.Bid live = listings.findBid(id).orElse(null);

            if (live == null || live.info().status() != ListingStatus.ACTIVE) {
                break;
            }

            UUID bidder = pool.get(random.nextInt(pool.size()));

            if (!bidder.equals(seller) && !bidder.equals(live.currentBidder())) {
                listings.placeBid(live, bidder, randomOffer(live, provider, random), expiresAt);
            }
        }
    }

    private Instant randomCreatedAt(boolean fresh,
                                    double durationSeconds,
                                    Random random) {
        Instant now = Instant.now();

        if (durationSeconds < 0) {
            return now.minusSeconds(random.nextInt(HISTORY_WINDOW_SECONDS));
        }

        long duration = Math.max(1, (long) durationSeconds);

        if (fresh) {
            return now.minusSeconds((long) (random.nextDouble() * duration * 0.9));
        }

        long window = Math.max(duration + 1, HISTORY_WINDOW_SECONDS);

        return now.minusSeconds(duration + 1 + (long) (random.nextDouble() * (window - duration - 1)));
    }

    private double randomPrice(Random random,
                               EconomyProvider provider) {
        double min = Math.max(1, economy.minPrice());
        double cap = economy.maxPrice() < 0 ? PRICE_CEILING : Math.min(economy.maxPrice(), PRICE_CEILING);
        double max = Math.max(min, cap);
        double low = Math.clamp(PRICE_FLOOR, min, max);
        double price = Math.clamp(roundTo(low * Math.pow(max / low, random.nextDouble()), 2), min, max);

        return provider.allowDecimals() ? price : Math.round(price);
    }

    private int randomAmount(ItemStack item,
                             Random random) {
        int max = item.getMaxStackSize();
        int min = Math.clamp(configs.main().listings().minAmount(), 1, max);

        return switch (random.nextInt(4)) {
            case 0 -> max;
            case 1 -> Math.max(min, max / 2);
            case 2 -> min;
            default -> min + random.nextInt(max - min + 1);
        };
    }

    private double randomOffer(Listing.Bid live,
                               EconomyProvider provider,
                               Random random) {
        BidService.NextOffer bounds = bids.nextOfferBounds(live);
        double offer = roundTo(bounds.min() + live.currentPrice() * MAX_RAISE_RATIO * random.nextDouble(), 3);

        if (!provider.allowDecimals()) {
            offer = Math.round(offer);
        }

        offer = Math.max(offer, bounds.min());

        return bounds.max() < 0 ? offer : Math.min(offer, bounds.max());
    }

    private static double roundTo(double value,
                                  int figures) {
        return BigDecimal.valueOf(value).round(new MathContext(figures)).doubleValue();
    }

    // Types

    public enum Mix {
        AUCTIONS,
        BIDS,
        MIXED
    }

    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(int completed, int total);
    }

    public record GenerateOptions(int count,
                                  Mix mix,
                                  long seed,
                                  int playerPoolSize) {}

    public record Result(int auctionsCreated,
                         int bidsCreated,
                         int purchasesSimulated,
                         int playersUsed,
                         long seed) {}

    public record Status(int trackedListings,
                         int syntheticPlayers,
                         int usableProviders) {}
}