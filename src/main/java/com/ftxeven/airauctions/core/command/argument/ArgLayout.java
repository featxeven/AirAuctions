package com.ftxeven.airauctions.core.command.argument;

import com.ftxeven.airauctions.core.command.CommandHandler.Arity;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

// Leading arguments followed by optional ones that config or permissions can switch off
public final class ArgLayout<K> {

    private final int leading;
    private final List<Slot<K>> slots = new ArrayList<>();

    private ArgLayout(int leading) {
        this.leading = leading;
    }

    public static <K> ArgLayout<K> of(int leading) {
        return new ArgLayout<>(leading);
    }

    public ArgLayout<K> slot(K key,
                             Presence presence) {
        slots.add(new Slot<>(key, presence));
        return this;
    }

    public Arity arity() {
        int min = leading;
        int max = leading;

        for (Slot<K> slot : slots) {
            if (slot.presence() == Presence.DISABLED) {
                continue;
            }

            max++;

            if (slot.presence() == Presence.REQUIRED) {
                min = max;
            }
        }

        return Arity.between(min, max);
    }

    // what was typed for 'key', null when it wasn't or the slot is off
    public @Nullable String read(String[] args,
                                 K key) {
        int index = leading;

        for (Slot<K> slot : slots) {
            if (slot.presence() == Presence.DISABLED) {
                continue;
            }

            if (slot.key().equals(key)) {
                return index < args.length ? args[index] : null;
            }

            index++;
        }

        return null;
    }

    // 'typed' moved to the positions the arguments have when nothing is off. Empty when there are too many
    public String[] declared(String[] typed) {
        List<String> declared = new ArrayList<>();
        int next = 0;

        while (next < Math.min(leading, typed.length)) {
            declared.add(typed[next++]);
        }

        for (Slot<K> slot : slots) {
            if (next == typed.length) {
                break;
            }

            declared.add(slot.presence() == Presence.DISABLED ? "" : typed[next++]);
        }

        return next < typed.length ? new String[0] : declared.toArray(String[]::new);
    }

    // Types

    public enum Presence {
        REQUIRED,
        OPTIONAL,
        DISABLED;

        public static Presence ofPermission(CommandSender sender,
                                            String permission) {
            return sender.hasPermission(permission) ? OPTIONAL : DISABLED;
        }

        public static Presence ofConfig(boolean enabled) {
            return enabled ? OPTIONAL : DISABLED;
        }
    }

    private record Slot<K>(K key,
                           Presence presence) {}
}