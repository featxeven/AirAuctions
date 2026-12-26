package com.ftxeven.airauctions.core.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;

// silent readers: a missing or invalid value gives the fallback
public final class SectionValues {

    private SectionValues() {
    }

    // Values

    public static String string(ConfigurationSection section,
                                String path,
                                String fallback) {
        return section.getString(path, fallback);
    }

    public static int integer(ConfigurationSection section,
                              String path,
                              int fallback) {
        return section.isInt(path) || section.isLong(path) ? section.getInt(path) : fallback;
    }

    public static double decimal(ConfigurationSection section,
                                 String path,
                                 double fallback) {
        return section.get(path) instanceof Number number ? number.doubleValue() : fallback;
    }

    public static boolean bool(ConfigurationSection section,
                               String path,
                               boolean fallback) {
        return section.isBoolean(path) ? section.getBoolean(path) : fallback;
    }

    public static List<String> stringList(ConfigurationSection section,
                                          String path) {
        return List.copyOf(section.getStringList(path));
    }

    public static List<String> stringOrList(ConfigurationSection section,
                                            String path) {
        return section.isString(path)
                ? List.of(section.getString(path, ""))
                : stringList(section, path);
    }

    public static <T extends Enum<T>> T enumOr(ConfigurationSection section,
                                               String path,
                                               Class<T> type,
                                               T fallback) {
        String raw = section.getString(path, "");

        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    // Sections

    public static ConfigurationSection orEmpty(@Nullable ConfigurationSection section) {
        return section != null ? section : new MemoryConfiguration();
    }

    // a map of a YAML list as a section, so that it reads like any other. Anything else gives an empty one
    public static ConfigurationSection toSection(@Nullable Object raw) {
        if (raw instanceof ConfigurationSection section) {
            return section;
        }

        return raw instanceof Map<?, ?> map
                ? new MemoryConfiguration().createSection("entry", map)
                : new MemoryConfiguration();
    }

    // each map of a YAML list through 'parser', with its number from 1. One it answers null for is left out
    public static <T> List<T> parseAll(List<Map<?, ?>> raw,
                                       BiFunction<ConfigurationSection, Integer, T> parser) {
        List<T> results = new ArrayList<>(raw.size());

        for (int i = 0; i < raw.size(); i++) {
            T parsed = parser.apply(toSection(raw.get(i)), i + 1);

            if (parsed != null) {
                results.add(parsed);
            }
        }

        return results;
    }
}