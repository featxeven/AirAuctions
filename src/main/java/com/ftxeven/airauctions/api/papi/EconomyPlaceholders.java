package com.ftxeven.airauctions.api.papi;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.util.MiniText;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

final class EconomyPlaceholders {

    private final ServiceManager services;
    private final ConfigManager configs;

    EconomyPlaceholders(ServiceManager services,
                        ConfigManager configs) {
        this.services = services;
        this.configs = configs;
    }

    // %spent_<period>[_economy][_plain]%
    @Nullable String spent(@Nullable OfflinePlayer viewer,
                           String key) {
        return viewer != null
                ? total(key, since -> services.history().spent(viewer.getUniqueId(), since))
                : null;
    }

    // %earned_<period>[_economy][_plain]%
    @Nullable String earned(@Nullable OfflinePlayer viewer,
                            String key) {
        return viewer != null
                ? total(key, since -> services.history().earned(viewer.getUniqueId(), since))
                : null;
    }

    // %volume_<period>[_economy][_plain]% - server-wide
    @Nullable String volume(@Nullable OfflinePlayer viewer,
                            String key) {
        return total(key, since -> services.history().volume(since));
    }

    // 'totals' looks up the amount per economy since a start time, null meaning all time
    private @Nullable String total(String key,
                                   Function<Instant, Map<String, Double>> totals) {
        String[] tokens = key.split("_");
        Period period = tokens.length > 0 ? Period.parse(tokens[0]) : null;

        if (period == null) {
            return null;
        }

        boolean plain = tokens.length > 1 && tokens[tokens.length - 1].equalsIgnoreCase("plain");
        String economyId = String.join("_", Arrays.copyOfRange(tokens, 1, tokens.length - (plain ? 1 : 0)));

        if (economyId.isEmpty()) {
            economyId = configs.expansions().economy().defaultCurrency();
        }

        Instant since = period.since(configs.main().formatting().timezone());
        double amount = totals.apply(since).getOrDefault(economyId, 0.0);
        String formatted = services.economy().format(economyId, amount);

        return plain ? MiniText.plain(formatted) : formatted;
    }

    private enum Period {
        DAILY,
        WEEKLY,
        MONTHLY,
        YEARLY,
        TOTAL;

        static @Nullable Period parse(String token) {
            try {
                return valueOf(token.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        // Null for TOTAL, which has no start
        @Nullable Instant since(ZoneId zone) {
            LocalDate today = LocalDate.now(zone);
            LocalDate start = switch (this) {
                case DAILY -> today;
                case WEEKLY -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                case MONTHLY -> today.withDayOfMonth(1);
                case YEARLY -> today.withDayOfYear(1);
                case TOTAL -> null;
            };

            return start != null ? start.atStartOfDay(zone).toInstant() : null;
        }
    }
}