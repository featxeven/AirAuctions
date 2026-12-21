package com.ftxeven.airauctions.service.listing;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.permission.PermissionTiers;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.Outcome;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.match.ItemMatcher;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.Cooldowns;
import com.ftxeven.airauctions.util.Scheduler;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

// everything that decides whether a listing may be created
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

    // all a new listing has to pass apart from the slot limits, which count listings (see checkListingLimits)
    public Outcome<Void> eligibleToList(Player seller,
                                        ItemStack item,
                                        int amount,
                                        double price,
                                        EconomyProvider provider,
                                        @Nullable Integer bidDurationSeconds) {
        return validate(seller, item, amount)
                .then(() -> bidDurationSeconds == null
                        ? Outcome.success()
                        : validateDuration(seller, bidDurationSeconds))
                .then(() -> economy.eligibleForPrice(price, provider))
                .then(() -> economy.eligibleForFee(seller, provider, economy.fee(seller, provider, price)));
    }

    // Seller and item

    public Outcome<Void> validate(Player seller,
                                  ItemStack item,
                                  int amount) {
        MainConfig.Restrictions restrictions = configs.main().restrictions();

        if (!seller.hasPermission(Permissions.Bypass.GAMEMODES)
                && restrictions.blockedGamemodes().contains(seller.getGameMode())) {
            return Outcome.denied("errors.limits.blocked-gamemode");
        }

        String world = seller.getWorld().getName();
        if (!seller.hasPermission(Permissions.Bypass.WORLDS) && restrictions.blockedWorlds().contains(world)) {
            return Outcome.denied("errors.limits.blocked-world", Map.of("world", world));
        }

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
                return Outcome.denied("errors.limits.cooldown", Map.of("timeout", TimeFormatter.duration(
                        Duration.ofSeconds((long) Math.ceil(remaining)),
                        configs.main().formatting(),
                        configs.lang())));
            }
        }

        return Outcome.success();
    }

    // Bid duration

    public DurationBounds durationBounds(Player seller) {
        MainConfig.Bids bids = configs.main().bids();
        int max = (int) PermissionTiers.resolveUnlimitedTier(
                seller,
                Permissions.Bypass.DURATION_TIME,
                bids.maxDuration());
        return new DurationBounds(bids.minDuration(), max);
    }

    // null stands for a duration that couldn't be read
    public Outcome<Void> validateDuration(Player seller,
                                          @Nullable Integer seconds) {
        DurationBounds bounds = durationBounds(seller);
        if (seconds != null && bounds.contains(seconds)) {
            return Outcome.success();
        }

        return Outcome.denied("bids.create.errors.invalid-duration", Map.of(
                "min", TimeFormatter.duration(
                        Duration.ofSeconds(bounds.min()),
                        configs.main().formatting(),
                        configs.lang()),
                "max", TimeFormatter.durationOrUnlimited(
                        bounds.max(),
                        configs.main().formatting(),
                        configs.lang())));
    }

    // Slot limits

    public Outcome<Void> withinLimits(UUID seller) {
        return limits(seller, maxActiveListings(seller), configs.main().listings().maxExpired());
    }

    // the same, counted off the main thread. 'then' runs on the seller's own
    public void checkListingLimits(Player seller,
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

    private Outcome<Void> limits(UUID seller,
                                 int activeLimit,
                                 int expiredLimit) {
        return activeLimit(seller, activeLimit)
                .then(() -> expiredLimit(seller, expiredLimit));
    }

    private Outcome<Void> activeLimit(UUID seller,
                                      int limit) {
        if (limit < 0) {
            return Outcome.success();
        }

        int used = listings.slotsInUse(seller);
        return used >= limit
                ? Outcome.denied("errors.limits.limit-reached", countOf(used, limit))
                : Outcome.success();
    }

    private Outcome<Void> expiredLimit(UUID seller,
                                       int limit) {
        if (limit < 0) {
            return Outcome.success();
        }

        int expired = listings.count(seller, ListingScope.EXPIRED);
        return expired >= limit
                ? Outcome.denied("errors.limits.expired-limit-reached", countOf(expired, limit))
                : Outcome.success();
    }

    private static Map<String, String> countOf(int count,
                                               int limit) {
        return Map.of("count", String.valueOf(count), "limit", String.valueOf(limit));
    }

    public int maxActiveListings(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);

        double base = online != null
                ? PermissionTiers.resolveUnlimitedTier(
                online,
                Permissions.Bypass.LIMIT,
                configs.main().listings().maxActive())
                : configs.main().listings().maxActive();

        if (base < 0) {
            return -1;
        }

        int extra = players.find(uuid).map(PlayerData::extraSlots).orElse(0);
        return (int) base + extra;
    }

    public int availableSlots(UUID uuid) {
        int max = maxActiveListings(uuid);
        if (max < 0) {
            return -1;
        }

        return Math.max(0, max - listings.slotsInUse(uuid));
    }

    // Cooldown

    public void markListed(UUID uuid) {
        cooldowns.hit(uuid);
    }

    public void clearCooldown(UUID uuid) {
        cooldowns.clear(uuid);
    }

    private boolean isDamaged(ItemStack item) {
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