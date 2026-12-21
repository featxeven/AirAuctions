package com.ftxeven.airauctions.core.gui.load;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

// Everything done to raw config: key checks, value reading, merging and slots
public final class Sections {

    private final Consumer<String> warn;

    public Sections(Consumer<String> warn) {
        this.warn = warn;
    }

    public Sections(Logger logger) {
        this(logger::warning);
    }

    // Reading

    // the map at 'key', or null when it isn't written
    public @Nullable ConfigurationSection map(ConfigurationSection sec,
                                              String key,
                                              String context) {
        ConfigurationSection map = sec.getConfigurationSection(key);

        if (map == null && sec.isSet(key)) {
            warn.accept(context + ": '" + key + "' must be a map, ignoring it");
        }

        return map;
    }

    public void warnUnknown(@Nullable ConfigurationSection sec,
                            Collection<String> allowed,
                            String context) {
        warnUnknown(sec, allowed, context, key -> "");
    }

    // 'hint' adds to the warning of a key, such as where it belongs
    public void warnUnknown(@Nullable ConfigurationSection sec,
                            Collection<String> allowed,
                            String context,
                            Function<String, String> hint) {
        if (sec == null) {
            return;
        }

        for (String key : sec.getKeys(false)) {
            if (!allowed.contains(key)) {
                warn.accept("Unknown key '" + key + "' in " + context + ", ignoring it" + hint.apply(key));
            }
        }
    }

    // The constant written at 'key', 'fallback' when nothing is written
    public <E extends Enum<E>> E enumOr(ConfigurationSection sec,
                                        String key,
                                        Class<E> type,
                                        E fallback,
                                        String path,
                                        String context) {
        if (!sec.isSet(key)) {
            return fallback;
        }

        E value = enumValue(sec.getString(key), type);

        if (value != null) {
            return value;
        }

        warn.accept("Invalid value '" + sec.getString(key) + "' at '" + path + "' in " + context + ", using " + fallback);
        return fallback;
    }

    public static <E extends Enum<E>> @Nullable E enumValue(@Nullable String raw,
                                                            Class<E> type) {
        if (raw == null) {
            return null;
        }

        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // A string or a list of lines. Null when 'key' isn't written
    public static @Nullable List<String> lines(ConfigurationSection sec,
                                               String key) {
        if (!sec.isSet(key)) {
            return null;
        }

        return sec.isList(key) ? sec.getStringList(key) : List.of(sec.getString(key, ""));
    }

    // Merging

    public static @Nullable ConfigurationSection merge(@Nullable ConfigurationSection base,
                                                       @Nullable ConfigurationSection override) {
        return merge(base, override, false);
    }

    // 'overrideLast' moves the keys 'override' writes after the ones it leaves alone
    public static @Nullable ConfigurationSection merge(@Nullable ConfigurationSection base,
                                                       @Nullable ConfigurationSection override,
                                                       boolean overrideLast) {
        if (base == null || override == null) {
            return override != null ? override : base;
        }

        YamlConfiguration merged = new YamlConfiguration();

        for (String key : base.getKeys(false)) {
            if (!overrideLast || !override.isSet(key)) {
                overlayKey(merged, base, key);
            }
        }

        for (String key : override.getKeys(false)) {
            if (overrideLast && base.isSet(key)) {
                overlayKey(merged, base, key);
            }

            overlayKey(merged, override, key);
        }

        return merged;
    }

    // Lays 'entry' over the template it names, if it names one
    public static ConfigurationSection extend(ConfigurationSection entry,
                                              Function<String, ConfigurationSection> templates,
                                              Logger logger,
                                              String context) {
        String name = entry.getString("template");

        if (name == null) {
            return entry;
        }

        ConfigurationSection template = templates.apply(name);

        if (template == null) {
            logger.warning("Unknown template '" + name + "' referenced by " + context);
            return entry;
        }

        return extend(entry, template);
    }

    // what 'entry' writes wins, key by key. The result no longer names a template
    public static ConfigurationSection extend(ConfigurationSection entry,
                                              ConfigurationSection template) {
        YamlConfiguration extended = new YamlConfiguration();

        overlay(extended, template);
        overlay(extended, entry);
        extended.set("template", null);

        return extended;
    }

    // replaces the section at 'key' of 'target' with a copy of 'source'
    public static void replace(ConfigurationSection target,
                               String key,
                               ConfigurationSection source) {
        target.set(key, null);
        overlay(target.createSection(key), source);
    }

    // Laying onto an empty section is a deep copy.
    private static void overlay(ConfigurationSection target,
                                ConfigurationSection source) {
        for (String key : source.getKeys(false)) {
            overlayKey(target, source, key);
        }
    }

    private static void overlayKey(ConfigurationSection target,
                                   ConfigurationSection source,
                                   String key) {
        ConfigurationSection nested = source.getConfigurationSection(key);

        if (nested == null) {
            target.set(key, source.get(key));
            return;
        }

        ConfigurationSection existing = target.getConfigurationSection(key);
        overlay(existing != null ? existing : target.createSection(key), nested);
    }

    // Slots: a number, "1-4,7", or a list of either

    public static Set<Integer> slots(@Nullable Object raw,
                                     String context,
                                     Logger logger) {
        Set<Integer> slots = new LinkedHashSet<>();

        if (raw != null) {
            for (Object entry : raw instanceof List<?> list ? list : List.of(raw)) {
                addSlots(slots, entry, context, logger);
            }
        }

        return slots;
    }

    // The same, without the slots an inventory of 'size' doesn't have
    public static Set<Integer> slots(@Nullable Object raw,
                                     int size,
                                     String context,
                                     Logger logger) {
        Set<Integer> slots = slots(raw, context, logger);

        slots.removeIf(slot -> {
            if (slot >= 0 && slot < size) {
                return false;
            }

            logger.warning("Slot " + slot + " in " + context + " is out of bounds (0-" + (size - 1) + "), skipping");
            return true;
        });

        return slots;
    }

    private static void addSlots(Set<Integer> slots,
                                 @Nullable Object entry,
                                 String context,
                                 Logger logger) {
        if (entry instanceof Number number) {
            slots.add(number.intValue());
            return;
        }

        if (!(entry instanceof String text)) {
            logger.warning("Invalid slot entry '" + entry + "' in " + context + ", skipping");
            return;
        }

        for (String part : text.split(",")) {
            String range = part.trim();

            if (range.isEmpty()) {
                continue;
            }

            int dash = range.indexOf('-', 1);

            try {
                int from = Integer.parseInt(dash < 0 ? range : range.substring(0, dash).trim());
                int to = dash < 0 ? from : Integer.parseInt(range.substring(dash + 1).trim());

                for (int slot = Math.min(from, to); slot <= Math.max(from, to); slot++) {
                    slots.add(slot);
                }
            } catch (NumberFormatException e) {
                logger.warning("Invalid slot '" + range + "' in " + context + ", skipping");
            }
        }
    }
}