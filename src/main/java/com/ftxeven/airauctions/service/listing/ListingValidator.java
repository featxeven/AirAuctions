package com.ftxeven.airauctions.service.listing;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.core.util.Cooldowns;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingType;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.permission.PermissionTiers;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.match.ItemMatcher;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

// the rules: where a player may list or bid from, what may be listed, how many listings fit,
// and what may be searched for
public final class ListingValidator {

    private final ConfigManager configs;
    private final PlayerService players;
    private final ItemMatcher matcher;
    private final ListingService listings;
    private final EconomyService economy;
    private final Cooldowns<UUID> cooldowns = new Cooldowns<>();

    public ListingValidator(ConfigManager configs,
                            PlayerService players,
                            ItemMatcher matcher,
                            ListingService listings,
                            EconomyService economy) {
        this.configs = configs;
        this.players = players;
        this.matcher = matcher;
        this.listings = listings;
        this.economy = economy;
    }

    // Whole listing

    // everything but the slot limits, which count listings (see checkLimits)
    public Outcome<Void> checkList(Player seller,
                                   ListingDraft draft) {
        EconomyProvider provider = economy.get(draft.economyId()).orElse(null);

        if (provider == null) {
            return Outcome.denied(Denial.UNAVAILABLE);
        }

        double price = draft.price();

        return checkItem(seller, draft.itemSnapshot(), draft.amount())
                .then(() -> draft.type() == ListingType.BID
                        ? checkDuration(seller, draft.bidDurationSeconds())
                        : Outcome.success())
                .then(() -> economy.checkPrice(price, provider))
                .then(() -> economy.checkFee(seller, provider, economy.fee(seller, provider, price)));
    }

    // Trader

    // the game mode and world a player is in, which limit both listing and bidding
    public Outcome<Void> checkTrader(Player player) {
        MainConfig.Restrictions restrictions = configs.main().restrictions();

        if (!player.hasPermission(Permissions.Bypass.GAMEMODES)
                && restrictions.blockedGamemodes().contains(player.getGameMode())) {
            return Outcome.denied("errors.limits.blocked-gamemode");
        }

        String world = player.getWorld().getName();

        if (!player.hasPermission(Permissions.Bypass.WORLDS) && restrictions.blockedWorlds().contains(world)) {
            return Outcome.denied("errors.limits.blocked-world", Map.of("world", world));
        }

        return Outcome.success();
    }

    // Seller and item

    public Outcome<Void> checkItem(Player seller,
                                   ItemStack item,
                                   int amount) {
        Outcome<Void> trader = checkTrader(seller);

        if (!trader.ok()) {
            return trader;
        }

        MainConfig.Restrictions restrictions = configs.main().restrictions();

        if (!restrictions.allowDamagedItems() && isDamaged(item)
                && !seller.hasPermission(Permissions.Bypass.DAMAGED_ITEMS)) {
            return Outcome.denied("errors.item.damaged");
        }

        if (!seller.hasPermission(Permissions.Bypass.BLACKLIST)
                && isBlacklisted(item, restrictions.blacklist())) {
            return Outcome.denied(restrictions.blacklist().asWhitelist()
                    ? "errors.item.not-whitelisted"
                    : "errors.item.blacklisted");
        }

        int minAmount = configs.main().listings().minAmount();

        if (minAmount > 0 && amount < minAmount) {
            return Outcome.denied("errors.economy.amount-too-low", Map.of("min", String.valueOf(minAmount)));
        }

        int cooldown = configs.main().listings().cooldown();

        if (cooldown > 0 && !seller.hasPermission(Permissions.Bypass.COOLDOWN)) {
            double remaining = cooldowns.remainingSeconds(seller.getUniqueId(), cooldown);

            if (remaining > 0) {
                return Outcome.denied("errors.limits.cooldown",
                        Map.of("timeout", duration((long) Math.ceil(remaining))));
            }
        }

        return Outcome.success();
    }

    public void markListed(UUID uuid) {
        cooldowns.start(uuid);
    }

    // Bid duration

    public DurationBounds durationBounds(Player seller) {
        MainConfig.Bids bids = configs.main().bids();
        int max = (int) PermissionTiers.resolveUnlimitedTier(
                seller, Permissions.Bypass.DURATION_TIME, bids.maxDuration());

        return new DurationBounds(bids.minDuration(), max);
    }

    // null stands for a duration that couldn't be read
    public Outcome<Void> checkDuration(Player seller,
                                       @Nullable Integer seconds) {
        DurationBounds bounds = durationBounds(seller);

        if (seconds != null && bounds.contains(seconds)) {
            return Outcome.success();
        }

        return Outcome.denied("bids.create.errors.invalid-duration", Map.of(
                "min", duration(bounds.min()),
                "max", TimeFormatter.durationOrUnlimited(
                        bounds.max(), configs.main().formatting(), configs.lang())));
    }

    // Slot limits

    public Outcome<Void> checkLimits(UUID seller) {
        return limits(seller, maxActiveListings(seller), configs.main().listings().maxExpired());
    }

    // the same, counted off the main thread. 'then' runs on the seller's own
    public void checkLimitsAsync(Player seller,
                                 Consumer<Outcome<Void>> then) {
        UUID uuid = seller.getUniqueId();
        int activeLimit = maxActiveListings(uuid);
        int expiredLimit = configs.main().listings().maxExpired();

        if (activeLimit < 0 && expiredLimit < 0) {
            then.accept(Outcome.success());
            return;
        }

        Scheduler.runAsync(() -> {
            Outcome<Void> result = limits(uuid, activeLimit, expiredLimit);
            Scheduler.runEntity(seller, () -> then.accept(result));
        });
    }

    public int maxActiveListings(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        double base = online != null
                ? PermissionTiers.resolveUnlimitedTier(
                online, Permissions.Bypass.LIMIT, configs.main().listings().maxActive())
                : configs.main().listings().maxActive();

        return base < 0
                ? -1
                : (int) base + players.find(uuid).map(PlayerData::extraSlots).orElse(0);
    }

    // -1 when unlimited
    public int availableSlots(UUID uuid) {
        int max = maxActiveListings(uuid);
        return max < 0 ? -1 : Math.max(0, max - listings.slotsInUse(uuid));
    }

    // Search

    // the query as it is searched for, null when nothing was written
    public Outcome<String> checkSearch(@Nullable String raw) {
        String query = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        int max = configs.main().restrictions().maxSearchLength();

        if (max >= 0 && query.length() > max) {
            return Outcome.denied("errors.limits.search-too-long", Map.of(
                    "length", String.valueOf(query.length()),
                    "limit", String.valueOf(max)));
        }

        return Outcome.success(query.isEmpty() ? null : query);
    }

    // Internals

    private Outcome<Void> limits(UUID seller,
                                 int activeLimit,
                                 int expiredLimit) {
        Outcome<Void> active = activeLimit < 0
                ? Outcome.success()
                : limit("errors.limits.limit-reached", listings.slotsInUse(seller), activeLimit);

        return active.then(() -> expiredLimit < 0
                ? Outcome.success()
                : limit("errors.limits.expired-limit-reached",
                listings.count(seller, ListingScope.EXPIRED), expiredLimit));
    }

    private static Outcome<Void> limit(String langKey,
                                       int used,
                                       int limit) {
        return used < limit
                ? Outcome.success()
                : Outcome.denied(langKey, Map.of("count", String.valueOf(used), "limit", String.valueOf(limit)));
    }

    private String duration(long seconds) {
        return TimeFormatter.duration(Duration.ofSeconds(seconds), configs.main().formatting(), configs.lang());
    }

    private static boolean isDamaged(ItemStack item) {
        return item.getItemMeta() instanceof Damageable damageable && damageable.getDamage() > 0;
    }

    private boolean isBlacklisted(ItemStack item,
                                  MainConfig.Blacklist blacklist) {
        return matcher.matches(item, blacklist.matchRules()) != blacklist.asWhitelist();
    }

    // a negative 'max' means unlimited
    public record DurationBounds(int min, int max) {

        public boolean contains(int seconds) {
            return seconds >= min && (max < 0 || seconds <= max);
        }

        public int clamp(int seconds) {
            return max < 0 ? Math.max(seconds, min) : Math.clamp(seconds, min, max);
        }
    }
}