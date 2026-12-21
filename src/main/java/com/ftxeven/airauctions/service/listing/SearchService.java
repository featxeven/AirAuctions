package com.ftxeven.airauctions.service.listing;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.service.Outcome;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

public final class SearchService {

    private final ConfigManager configs;

    public SearchService(ConfigManager configs) {
        this.configs = configs;
    }

    public @Nullable String normalize(@Nullable String rawQuery) {
        if (rawQuery == null) {
            return null;
        }

        String trimmed = rawQuery.trim().toLowerCase(Locale.ROOT);
        return trimmed.isEmpty() ? null : trimmed;
    }

    public Outcome<Void> validate(@Nullable String normalizedQuery) {
        int max = maxLength();
        if (normalizedQuery == null || max < 0 || normalizedQuery.length() <= max) {
            return Outcome.success();
        }

        return Outcome.denied("errors.limits.search-too-long", Map.of(
                "length", String.valueOf(normalizedQuery.length()),
                "limit", String.valueOf(max)));
    }

    public int maxLength() {
        return configs.main().restrictions().maxSearchLength();
    }
}