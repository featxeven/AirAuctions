package com.ftxeven.airauctions.service.confirmation;

import com.ftxeven.airauctions.core.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// what is waiting for a player to confirm it, one per player and type
public final class ConfirmationService {

    private final Map<Key, Pending> pending = new ConcurrentHashMap<>();

    // replaces what was waiting under 'type'. A negative timeout never expires
    public void request(Player player,
                        String type,
                        int timeoutSeconds,
                        Object context,
                        Runnable onExpire) {
        Key key = new Key(player.getUniqueId(), type);
        discard(key);

        ScheduledTask timer = null;

        if (timeoutSeconds >= 0) {
            timer = Scheduler.runEntityLater(player, () -> expire(key), timeoutSeconds * 20L);

            if (timer == null) {
                return; // the player is already gone
            }
        }

        pending.put(key, new Pending(context, timer, onExpire));
    }

    // removes what was waiting and hands it over
    @SuppressWarnings("unchecked")
    public <T> Optional<T> take(UUID player,
                                String type) {
        return discard(new Key(player, type)).map(removed -> (T) removed.context());
    }

    public void cancel(UUID player,
                       String type) {
        discard(new Key(player, type));
    }

    public void clear(UUID player) {
        pending.keySet().stream()
                .filter(key -> key.player().equals(player))
                .forEach(this::discard);
    }

    // Internals

    private void expire(Key key) {
        discard(key).ifPresent(expired -> expired.onExpire().run());
    }

    private Optional<Pending> discard(Key key) {
        Pending removed = pending.remove(key);

        if (removed != null && removed.timer() != null) {
            removed.timer().cancel();
        }

        return Optional.ofNullable(removed);
    }

    // Types

    private record Key(UUID player,
                       String type) {}

    private record Pending(Object context,
                           @Nullable ScheduledTask timer,
                           Runnable onExpire) {}
}