package com.ftxeven.airauctions.api.papi;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.nav.BackLink;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.config.LayoutConfig;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.service.player.PlayerService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class GuiPlaceholders {

    private static final String FILTER_PREFIX = "filter_";
    private static final String SORT_PREFIX = "sort_";
    private static final String SLOT_PREFIX = "slot_";
    private static final String ID_SUFFIX = "_id";

    // What %slot_<index>% says for a listing slot with nothing drawn in it
    private static final String SLOT_LOCKED = "locked";
    private static final String SLOT_EMPTY = "empty";

    private final ListingGuiManager guis;
    private final ConfigManager configs;
    private final PlayerService players;

    GuiPlaceholders(ListingGuiManager guis,
                    ConfigManager configs,
                    PlayerService players) {
        this.guis = guis;
        this.configs = configs;
        this.players = players;
    }

    @Nullable String resolve(Player viewer,
                             String key) {
        GuiSession session = guis.guis().session(viewer);

        if (session == null) {
            return "";
        }

        String lower = key.toLowerCase(Locale.ROOT);

        return switch (lower) {
            case "id" -> session.definition().id();
            case "previous_id" -> previousId(session);
            case "page" -> String.valueOf(session.page());
            case "pages" -> String.valueOf(session.totalPages());
            case "has_next_page" -> String.valueOf(session.page() < session.totalPages());
            case "has_previous_page" -> String.valueOf(session.page() > 1);
            case "open" -> "true";
            case "target" -> target(session);
            case "target_name" -> targetName(session);
            case "search" -> attribute(session, SessionKeys.SEARCH_QUERY);
            case "sort_dimension" -> attribute(session, SessionKeys.SORT_DIMENSION);
            default -> prefixed(session, lower);
        };
    }

    private String previousId(GuiSession session) {
        BackLink back = session.navBack();
        return back != null ? back.screen().guiId() : "";
    }

    private String target(GuiSession session) {
        UUID target = session.target();
        return target != null ? target.toString() : "";
    }

    private String targetName(GuiSession session) {
        UUID target = session.target();
        return target != null ? players.name(target) : "";
    }

    private String attribute(GuiSession session,
                             String attributeKey) {
        String value = session.attribute(attributeKey, String.class);
        return value != null ? value : "";
    }

    // filter_<dimension>[_id], sort_<dimension>[_id] and slot_<index>
    private @Nullable String prefixed(GuiSession session,
                                      String key) {
        if (key.startsWith(FILTER_PREFIX)) {
            return cycler(session, key.substring(FILTER_PREFIX.length()), true);
        }

        if (key.startsWith(SORT_PREFIX)) {
            return cycler(session, key.substring(SORT_PREFIX.length()), false);
        }

        if (key.startsWith(SLOT_PREFIX)) {
            return slot(session, key.substring(SLOT_PREFIX.length()));
        }

        return null;
    }

    // the selected filter or sort: its display name, or its id with _id
    private @Nullable String cycler(GuiSession session,
                                    String rest,
                                    boolean filter) {
        boolean idOnly = rest.endsWith(ID_SUFFIX);
        String dimension = idOnly
                ? rest.substring(0, rest.length() - ID_SUFFIX.length())
                : rest;

        boolean known = filter
                ? ListingOptions.FILTERS.contains(dimension)
                : ListingOptions.isSortDimension(dimension);

        if (!known) {
            return null;
        }

        String selected = attribute(session, filter
                ? SessionKeys.filter(dimension)
                : SessionKeys.sort(dimension));

        if (idOnly || selected.isEmpty()) {
            return selected;
        }

        Map<String, String> options = filter
                ? ListingOptions.filters(configs, dimension)
                : ListingOptions.sorts(configs, dimension);

        return options.getOrDefault(selected, selected);
    }

    private @Nullable String slot(GuiSession session,
                                  String index) {
        int slot;

        try {
            slot = Integer.parseInt(index);
        } catch (NumberFormatException e) {
            return null;
        }

        GuiSession.DynamicSlot drawn = session.dynamicSlot(slot);

        if (drawn != null) {
            return drawn.kind() != null ? drawn.kind() : "";
        }

        LayoutConfig layout = guis.layouts().of(session.definition());

        if (!layout.listingSlots().contains(slot)) {
            return "";
        }

        return layout.availableSlots().enabled() ? SLOT_LOCKED : SLOT_EMPTY;
    }
}