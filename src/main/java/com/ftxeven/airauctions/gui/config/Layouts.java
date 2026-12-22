package com.ftxeven.airauctions.gui.config;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.config.GuiConfig;
import com.ftxeven.airauctions.core.gui.config.ItemConfig;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.gui.load.ConfigReader;
import com.ftxeven.airauctions.core.gui.load.Sections;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.model.ListingScope;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Every GUI's 'layout' section, read once per load, and which one applies to what is being drawn.
public final class Layouts {

    // contexts and pages can share a 'layout' section yet differ in how many slots they have
    private record LayoutKey(ConfigurationSection section, int size) {
    }

    private final GuiManager guis;
    private final Map<LayoutKey, LayoutConfig> cache = new ConcurrentHashMap<>();

    public Layouts(GuiManager guis) {
        this.guis = guis;
    }

    // Reads every layout up front, so that its warnings show at startup.
    public void load() {
        for (String id : guis.ids()) {
            guis.definition(id).ifPresent(config -> {
                of(config);

                config.pages().values().forEach(page ->
                        read(page.layout(), id, page.settings().inventory().size()));

                config.contexts().values().forEach(context -> {
                    read(context.layout(), id, context.settings().inventory().size());

                    context.pages().values().forEach(page ->
                            read(page.layout(), id, page.settings().inventory().size()));
                });
            });
        }
    }

    public void reload() {
        cache.clear();
        load();
    }

    public LayoutConfig of(GuiConfig config) {
        return read(config.layout(), config.id(), config.settings().inventory().size());
    }

    // The layout a listing in 'scope' is drawn with. An expired or stored listing shown inside an active GUI is
    // drawn the way its own GUI draws it.
    public LayoutConfig forListing(GuiSession session, @Nullable ListingScope scope) {
        GuiConfig current = session.definition();

        if (scope == null || scope == ListingScope.ACTIVE) {
            return of(current);
        }

        String id = homeOf(scope, current.id());
        List<String> chain = session.originChain().stream()
                .map(origin -> homeOf(scope, origin))
                .toList();

        if (id.equals(current.id()) && chain.equals(session.originChain())) {
            return of(current);
        }

        return guis.definition(id)
                .map(home -> of(home.effective(chain).forPage(session.page())))
                .orElseGet(() -> of(current));
    }

    private static String homeOf(ListingScope scope, String guiId) {
        boolean self = guiId.equals(GuiIds.PLAYER_ACTIVE);

        if (!self && !guiId.equals(GuiIds.TARGET_ACTIVE)) {
            return guiId;
        }

        return switch (scope) {
            case ACTIVE -> guiId;
            case EXPIRED -> self ? GuiIds.PLAYER_EXPIRED : GuiIds.TARGET_EXPIRED;
            case STORAGE -> self ? GuiIds.PLAYER_STORAGE : GuiIds.TARGET_STORAGE;
        };
    }

    // Reading

    private LayoutConfig read(@Nullable ConfigurationSection section, String guiId, int size) {
        return section == null
                ? LayoutConfig.EMPTY
                : cache.computeIfAbsent(new LayoutKey(section, size),
                key -> parse(section, size, "GUI '" + guiId + "' layout"));
    }

    private LayoutConfig parse(ConfigurationSection sec, int size, String context) {
        ConfigReader reader = guis.reader();
        ConfigurationSection bidder = sec.getConfigurationSection("bidder");

        return new LayoutConfig(
                cycler(sec.getConfigurationSection("filters"), reader, context + " filters"),
                cycler(sec.getConfigurationSection("sorts"), reader, context + " sorts"),
                slots(sec, "listing-slots", size, reader, context),
                listing(sec.getConfigurationSection("listing"), reader, context + " listing"),
                slots(sec, "bidder-slots", size, reader, context),
                bidder != null ? reader.itemTemplate(bidder, context + " bidder") : null,
                slots(sec, "shulker-slots", size, reader, context),
                available(sec.getConfigurationSection("available-slots"), reader, context + " available-slots")
        );
    }

    private static @Nullable Set<Integer> slots(ConfigurationSection sec,
                                                String key,
                                                int size,
                                                ConfigReader reader,
                                                String context) {
        return sec.isSet(key)
                ? Sections.slots(sec.get(key), size, context + " " + key, reader.logger())
                : null;
    }

    private static LayoutConfig.@Nullable Cycler cycler(@Nullable ConfigurationSection sec,
                                                        ConfigReader reader,
                                                        String context) {
        if (sec == null) {
            return null;
        }

        Map<String, LayoutConfig.Cycler.Format> formats = new LinkedHashMap<>();
        ConfigurationSection formatSec = sec.getConfigurationSection("format");

        if (formatSec != null) {
            for (String key : formatSec.getKeys(false)) {
                ConfigurationSection entry = formatSec.getConfigurationSection(key);

                if (entry == null) {
                    continue;
                }

                String label = context + " format." + key;

                formats.put(key, new LayoutConfig.Cycler.Format(
                        reader.aliases().expand(entry.getString("selected", ""), label + " selected"),
                        reader.aliases().expand(entry.getString("unselected", ""), label + " unselected")
                ));
            }
        }

        return new LayoutConfig.Cycler(sec.getStringList("excluded"), formats);
    }

    // Written as one item for every listing, or as a map of variants.
    private static LayoutConfig.@Nullable ListingRender listing(@Nullable ConfigurationSection sec,
                                                                ConfigReader reader,
                                                                String context) {
        if (sec == null) {
            return null;
        }

        if (sec.getKeys(false).stream().anyMatch(ItemConfig.KEYS::contains)) {
            return new LayoutConfig.ListingRender(reader.itemTemplate(sec, context), Map.of());
        }

        Map<String, Tiered> variants = new LinkedHashMap<>();

        for (String key : sec.getKeys(false)) {
            ConfigurationSection entry = sec.getConfigurationSection(key);

            if (entry != null) {
                variants.put(key, reader.itemTemplate(entry, context + " '" + key + "'"));
            }
        }

        return variants.isEmpty() ? null : new LayoutConfig.ListingRender(null, variants);
    }

    private static LayoutConfig.@Nullable AvailableSlots available(@Nullable ConfigurationSection sec,
                                                                   ConfigReader reader,
                                                                   String context) {
        return sec != null
                ? new LayoutConfig.AvailableSlots(sec.getBoolean("enabled", false), reader.itemTemplate(sec, context))
                : null;
    }
}