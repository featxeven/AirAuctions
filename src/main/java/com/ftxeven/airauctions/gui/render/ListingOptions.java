package com.ftxeven.airauctions.gui.render;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.database.query.ListingSort;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.model.ListingType;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import com.ftxeven.airauctions.core.message.MiniText;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

// What listings can be filtered, sorted and searched by.
public final class ListingOptions {

    public static final Set<String> FILTERS = Set.of("category", "type", "economy");

    public static final Map<String, ListingType> TYPES = Map.of(
            "auctions", ListingType.AUCTION,
            "bids", ListingType.BID
    );

    private static final Map<String, Map<String, ListingSort>> ORDERS = Map.of(
            "active", orders("newest_date", "oldest_date"),
            "unclaimed", orders("purges_latest", "purges_soonest"),
            "history", orders("newest_transaction", "oldest_transaction")
    );

    private ListingOptions() {
    }

    // Filters: id -> display name, in the order they cycle.
    public static LinkedHashMap<String, String> filters(ConfigManager configs, String dimension) {
        return switch (dimension) {
            case "category" -> {
                LinkedHashMap<String, String> options = new LinkedHashMap<>();
                configs.filter().categories().forEach((key, category) -> options.put(key, category.displayName()));
                yield options;
            }
            case "type" -> new LinkedHashMap<>(configs.main().listings().filterTypes());
            case "economy" -> economy(configs, true);
            default -> new LinkedHashMap<>();
        };
    }

    public static LinkedHashMap<String, String> economy(ConfigManager configs, boolean includeAll) {
        LinkedHashMap<String, String> options = new LinkedHashMap<>();

        configs.expansions().economy().providers().forEach((key, provider) -> {
            if (provider.enabled() && (includeAll || !key.equals("all"))) {
                options.put(key, MiniText.plain(provider.displayName()));
            }
        });

        return options;
    }

    // Sorts

    public static boolean isSortDimension(String dimension) {
        return ORDERS.containsKey(dimension);
    }

    public static String sortDimension(ListingScope scope) {
        return scope == ListingScope.ACTIVE ? "active" : "unclaimed";
    }

    public static LinkedHashMap<String, String> sorts(ConfigManager configs, String dimension) {
        return new LinkedHashMap<>(configs.main().listings().sort().options(dimension));
    }

    public static ListingSort order(String dimension, String key) {
        return ORDERS.get(dimension).getOrDefault(key, ListingSort.NEWEST);
    }

    private static Map<String, ListingSort> orders(String newest, String oldest) {
        return Map.of(
                newest, ListingSort.NEWEST,
                oldest, ListingSort.OLDEST,
                "highest_price", ListingSort.PRICE_HIGH,
                "lowest_price", ListingSort.PRICE_LOW,
                "alphabetical", ListingSort.ALPHABETICAL,
                "amount", ListingSort.AMOUNT
        );
    }

    // What "claim all" / "collect all" covers, narrowed by a search when there is one.
    public static ListingQuery reclaimQuery(UUID owner,
                                            ReclaimService.ReclaimKind kind,
                                            @Nullable String search) {
        return search == null
                ? ListingQuery.owned(owner, kind.scope())
                : ListingQuery.builder(kind.scope(), 1).owner(owner).search(search).build();
    }
}