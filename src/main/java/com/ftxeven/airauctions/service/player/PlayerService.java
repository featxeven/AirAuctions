package com.ftxeven.airauctions.service.player;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.ftxeven.airauctions.core.cache.WriteBehind;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.database.DatabaseManager;
import com.ftxeven.airauctions.database.cache.CacheManager;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.service.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class PlayerService {

    private final CacheManager cache;
    private final DatabaseManager database;
    private final EconomyService economy;

    public PlayerService(CacheManager cache,
                         DatabaseManager database,
                         EconomyService economy) {
        this.cache = cache;
        this.database = database;
        this.economy = economy;
    }

    // Lookups

    public Optional<PlayerData> find(UUID uuid) {
        return cache.players().find(uuid);
    }

    public Optional<PlayerData> findByName(String name) {
        return cache.players().findByName(name);
    }

    public Map<UUID, PlayerData> findAll(Collection<UUID> uuids) {
        return cache.players().findAll(uuids);
    }

    // the raw uuid when unknown, so a name is never blank
    public String name(UUID uuid) {
        return find(uuid).map(PlayerData::name).orElse(uuid.toString());
    }

    public List<UUID> findByNamePrefix(String prefix) {
        return database.players().findByNamePrefix(prefix);
    }

    public Set<UUID> allUuids() {
        return database.players().findAllUuids();
    }

    // Joining

    // 'onLoaded' runs off the main thread
    public void join(Player player,
                     Runnable onLoaded) {
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        PlayerData.Skin skin = skinOf(player);

        Scheduler.runAsync(() -> {
            database.players().upsert(uuid, name, skin);
            database.players().find(uuid).ifPresent(cache.players()::warm);
            onLoaded.run();
        });
    }

    public void registerSynthetic(UUID uuid,
                                  String name) {
        database.players().upsert(uuid, name, PlayerData.Skin.EMPTY);
        database.players().find(uuid).ifPresent(cache.players()::warm);
    }

    // Extra slots

    public SlotAdjustment adjustExtraSlots(UUID uuid,
                                           int delta) {
        if (delta < 0) {
            delta = -Math.min(-delta, find(uuid).map(PlayerData::extraSlots).orElse(0));
        }

        int total = database.players().adjustExtraSlots(uuid, delta);
        cache.players().invalidate(uuid);

        return new SlotAdjustment(Math.abs(delta), total);
    }

    // Money owed: paid on the spot to online players, otherwise kept until they join

    public void payout(UUID recipient,
                       String economyId,
                       double amount) {
        give(recipient, economyId, amount, Owed.EARNINGS);
    }

    public void refund(UUID recipient,
                       String economyId,
                       double amount) {
        give(recipient, economyId, amount, Owed.REFUNDS);
    }

    // removes what was kept for a player and returns it by currency, for 'pay'. Reaches the database,
    // so call it off the server's threads
    public Map<String, Double> takePending(UUID uuid,
                                           Owed owed) {
        Map<String, Double> amounts = switch (owed) {
            case EARNINGS -> database.players().takePendingEarnings(uuid);
            case REFUNDS -> database.players().takePendingRefunds(uuid);
        };

        if (!amounts.isEmpty()) {
            cache.players().invalidate(uuid);
        }

        return amounts;
    }

    // whatever can't be deposited is kept again
    public void pay(UUID uuid,
                    Owed owed,
                    Map<String, Double> amounts) {
        amounts.forEach((economyId, amount) -> give(uuid, economyId, amount, owed));
    }

    // Internals

    private void give(UUID recipient,
                      String economyId,
                      double amount,
                      Owed owed) {
        Optional<EconomyProvider> provider = economy.get(economyId);

        if (provider.isPresent()
                && Bukkit.getPlayer(recipient) != null
                && provider.get().deposit(Bukkit.getOfflinePlayer(recipient), amount)) {
            return;
        }

        write(recipient, "record pending " + owed + " of " + amount + " " + economyId, () -> {
            switch (owed) {
                case EARNINGS -> database.players().addPendingEarnings(recipient, economyId, amount);
                case REFUNDS -> database.players().addPendingRefunds(recipient, economyId, amount);
            }
        });
    }

    private void write(UUID uuid,
                       String description,
                       WriteBehind.Write write) {
        cache.writes().append(() -> {
            try {
                write.execute();
            } catch (Exception e) {
                throw new Exception("Could not " + description + " for " + uuid, e);
            }

            cache.players().invalidate(uuid);
        });
    }

    private static PlayerData.Skin skinOf(Player player) {
        for (ProfileProperty property : player.getPlayerProfile().getProperties()) {
            if ("textures".equals(property.getName())
                    && property.getSignature() != null && !property.getSignature().isEmpty()) {
                return new PlayerData.Skin(property.getValue(), property.getSignature());
            }
        }

        return PlayerData.Skin.EMPTY;
    }

    // Types

    public enum Owed {
        EARNINGS,
        REFUNDS
    }

    public record SlotAdjustment(int applied, int total) {}
}