package com.ftxeven.airauctions.core.gui.nav;

import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// what each player's screens remember: where each one was last left ('live'), and the fields a 'restore:<...>' pinned
// for the next time it is shown ('locked')
public final class ScreenMemory {

    public record Locked(@Nullable Integer page,
                         Map<String, String> attributes) {

        public static final Locked EMPTY = new Locked(null, Map.of());

        public Locked {
            attributes = Map.copyOf(attributes);
        }
    }

    private final Map<UUID, Map<ScreenKey, ScreenState>> live = new ConcurrentHashMap<>();
    private final Map<UUID, Map<ScreenKey, Locked>> locked = new ConcurrentHashMap<>();

    public ScreenState live(UUID player, ScreenKey screen) {
        Map<ScreenKey, ScreenState> byScreen = live.get(player);
        ScreenState state = byScreen != null ? byScreen.get(screen) : null;

        return state != null ? state : ScreenState.DEFAULT;
    }

    // Reads and consumes: a pin applies to one navigation only
    public Locked takeLocked(UUID player, ScreenKey screen) {
        Map<ScreenKey, Locked> byScreen = locked.get(player);
        Locked state = byScreen != null ? byScreen.remove(screen) : null;

        return state != null ? state : Locked.EMPTY;
    }

    public void lock(UUID player,
                     ScreenKey screen,
                     @Nullable Integer page,
                     Map<String, String> attributes) {
        Map<ScreenKey, Locked> byScreen = locked.computeIfAbsent(player, ignored -> new ConcurrentHashMap<>());
        Locked existing = byScreen.getOrDefault(screen, Locked.EMPTY);

        Map<String, String> merged = new LinkedHashMap<>(existing.attributes());
        attributes.forEach((key, value) -> {
            if (value != null) {
                merged.put(key, value);
            }
        });

        byScreen.put(screen, new Locked(page != null ? page : existing.page(), merged));
    }

    public void recordLive(UUID player,
                           ScreenKey screen,
                           ScreenState state) {
        live.computeIfAbsent(player, ignored -> new ConcurrentHashMap<>()).put(screen, state);

        // a pinned page the screen turned out not to have is corrected to the one it has
        Map<ScreenKey, Locked> byScreen = locked.get(player);
        Locked existing = byScreen != null ? byScreen.get(screen) : null;

        if (existing != null && existing.page() != null && existing.page() != state.page()) {
            byScreen.put(screen, new Locked(state.page(), existing.attributes()));
        }
    }

    public void forget(UUID player) {
        live.remove(player);
        locked.remove(player);
    }
}