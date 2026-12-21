package com.ftxeven.airauctions.util;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

public final class YamlMaps {

    private YamlMaps() {}

    public static ConfigurationSection toSection(Object raw) {
        if (raw instanceof ConfigurationSection section) {
            return section;
        }

        MemoryConfiguration section = new MemoryConfiguration();
        if (raw instanceof Map<?, ?> map) {
            populate(section, map);
        }

        return section;
    }

    // Reads each entry of a YAML list of maps (priority tiers, animation frames), numbered from 1.
    // An entry the parser answers null for is left out.
    public static <T> List<T> parseAll(List<Map<?, ?>> raw,
                                       BiFunction<ConfigurationSection, Integer, T> parser) {
        List<T> results = new ArrayList<>(raw.size());
        int index = 0;

        for (Map<?, ?> entry : raw) {
            index++;

            T parsed = parser.apply(toSection(entry), index);

            if (parsed != null) {
                results.add(parsed);
            }
        }

        return results;
    }

    private static void populate(ConfigurationSection section,
                                 Map<?, ?> map) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            Object value = entry.getValue();

            if (value instanceof Map<?, ?> nested) {
                populate(section.createSection(key), nested);
            } else {
                section.set(key, value);
            }
        }
    }
}