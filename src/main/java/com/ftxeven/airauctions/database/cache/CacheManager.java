package com.ftxeven.airauctions.database.cache;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.StorageConfig;
import com.ftxeven.airauctions.core.cache.WriteBehind;
import com.ftxeven.airauctions.database.DatabaseManager;
import com.ftxeven.airauctions.database.cache.sync.CacheSync;
import com.ftxeven.airauctions.database.cache.sync.RedisCacheSync;
import com.ftxeven.airauctions.core.util.Scheduler;
import org.bukkit.plugin.java.JavaPlugin;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.time.Duration;

public final class CacheManager {

    private final WriteBehind writes;
    private final ListingCache listings;
    private final PlayerCache players;
    private final HistoryCache history;
    private final CacheSync sync;

    public CacheManager(JavaPlugin plugin,
                        ConfigManager configs,
                        DatabaseManager database) {
        writes = new WriteBehind("airauctions-writeback", plugin.getLogger());

        StorageConfig.Redis redis = configs.storage().redis();
        String serverId = configs.storage().serverId();
        boolean redisActive = redis.enabled() && hasServerId(plugin, serverId);

        sync = redisActive
                ? new RedisCacheSync(plugin, buildJedisPool(redis), redis, serverId)
                : CacheSync.disabled();

        listings = new ListingCache(database.listings(), sync);
        listings.loadAll();

        players = new PlayerCache(
                database.players(),
                sync,
                Duration.ofMinutes(5)
        );

        history = new HistoryCache();

        if (redisActive && redis.resyncInterval() > 0) {
            long periodTicks = redis.resyncInterval() * 20L;
            Scheduler.runGlobalTimer(this::resync, periodTicks, periodTicks);
        }
    }

    public WriteBehind writes() {
        return writes;
    }

    public ListingCache listings() {
        return listings;
    }

    public PlayerCache players() {
        return players;
    }

    public HistoryCache history() {
        return history;
    }

    public void close() {
        writes.close();
        sync.close();
    }

    private void resync() {
        Scheduler.runAsync(() -> {
            listings.reload();
            players.invalidateAll();
            history.invalidateAll();
        });
    }

    // Every server must identify itself so it can ignore the invalidations it published itself

    private static boolean hasServerId(JavaPlugin plugin,
                                       String serverId) {
        if (!serverId.isBlank()) {
            return true;
        }

        plugin.getLogger().severe(
                "Redis is enabled but 'server-id' is empty in storage.yml. Set a unique server-id "
                        + "on every server, cross-server sync stays disabled until then."
        );

        return false;
    }

    private JedisPool buildJedisPool(StorageConfig.Redis redis) {
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(redis.poolSize());

        JedisClientConfig clientConfig = DefaultJedisClientConfig.builder()
                .password(redis.password().isBlank() ? null : redis.password())
                .database(redis.database())
                .timeoutMillis(redis.timeout())
                .build();

        return new JedisPool(
                poolConfig,
                new HostAndPort(redis.host(), redis.port()),
                clientConfig
        );
    }
}