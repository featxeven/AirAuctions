package com.ftxeven.airauctions.core.gui.config;

import org.bukkit.event.inventory.InventoryClickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

public record ItemConfig(String key,
                         Set<Integer> slots,
                         Tiered template
) {
    // what an item (or a layout entry that is one) may hold
    public static final Set<String> KEYS = Schemas.ItemFields.SCHEMA.keys();

    public ItemConfig {
        slots = Collections.unmodifiableSet(new LinkedHashSet<>(slots));
    }

    public record Animation(int interval,
                            boolean loop,
                            List<Props> frames
    ) implements Props.Texts {
        public Animation {
            frames = List.copyOf(frames);
        }

        @Override
        public void texts(Consumer<String> sink) {
            frames.forEach(frame -> frame.texts(sink));
        }
    }

    // 'key' is how the click is written under 'actions'; 'group' a key that covers both shift clicks
    public enum ClickType {
        LEFT("left", null),
        RIGHT("right", null),
        LEFT_SHIFT("left-shift", "shift"),
        RIGHT_SHIFT("right-shift", "shift"),
        DROP("drop", null),
        CONTROL_DROP("control-drop", null),
        NUMBER("number", null),
        OFFHAND("offhand", null);

        private final String key;
        private final @Nullable String group;

        ClickType(String key, @Nullable String group) {
            this.key = key;
            this.group = group;
        }

        public String key() {
            return key;
        }

        public @Nullable String group() {
            return group;
        }

        public static @Nullable ClickType from(InventoryClickEvent event) {
            return switch (event.getClick()) {
                case LEFT -> LEFT;
                case RIGHT -> RIGHT;
                case SHIFT_LEFT -> LEFT_SHIFT;
                case SHIFT_RIGHT -> RIGHT_SHIFT;
                case DROP -> DROP;
                case CONTROL_DROP -> CONTROL_DROP;
                case NUMBER_KEY -> NUMBER;
                case SWAP_OFFHAND -> OFFHAND;
                default -> null;
            };
        }
    }
}