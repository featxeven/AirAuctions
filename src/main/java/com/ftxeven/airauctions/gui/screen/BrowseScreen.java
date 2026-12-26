package com.ftxeven.airauctions.gui.screen;

import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import com.ftxeven.airauctions.database.query.FacetCounts;
import com.ftxeven.airauctions.database.query.FilterableQuery;
import com.ftxeven.airauctions.database.query.HistoryQuery;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.database.query.ListingSort;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.config.LayoutConfig;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

// every paged, filtered and sorted list: the market, a player's listings, history and search results
public final class BrowseScreen extends ListingScreen {

    public enum Source {
        MARKET(ListingScope.ACTIVE),
        ACTIVE(ListingScope.ACTIVE),
        EXPIRED(ListingScope.EXPIRED),
        STORAGE(ListingScope.STORAGE),
        HISTORY(null);

        private final @Nullable ListingScope scope;

        Source(@Nullable ListingScope scope) {
            this.scope = scope;
        }
    }

    private static final String SLOT_AVAILABLE = "available";

    // What a search looks through, by the screen it was started from. Anything else searches the market
    private static final Map<String, Source> SEARCHABLE = Map.of(
            GuiIds.PLAYER_ACTIVE, Source.ACTIVE,
            GuiIds.TARGET_ACTIVE, Source.ACTIVE,
            GuiIds.PLAYER_EXPIRED, Source.EXPIRED,
            GuiIds.TARGET_EXPIRED, Source.EXPIRED,
            GuiIds.PLAYER_STORAGE, Source.STORAGE,
            GuiIds.TARGET_STORAGE, Source.STORAGE,
            GuiIds.PLAYER_HISTORY, Source.HISTORY,
            GuiIds.TARGET_HISTORY, Source.HISTORY
    );

    // Null for the search screen, whose source depends on where it was opened from
    private final @Nullable Source fixed;

    private BrowseScreen(ListingGuiManager guis, @Nullable Source fixed) {
        super(guis);
        this.fixed = fixed;
    }

    public static BrowseScreen of(ListingGuiManager guis, Source source) {
        return new BrowseScreen(guis, source);
    }

    public static BrowseScreen search(ListingGuiManager guis) {
        return new BrowseScreen(guis, null);
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        Source source = source(session);
        UUID owner = listOwner(viewer, session, source);
        String search = fixed == null ? session.attribute(SessionKeys.SEARCH_QUERY, String.class) : null;

        if (fixed == null) {
            session.placeholders().put("query", search != null ? search : "");
        }

        if (owner != null) {
            session.placeholders().put("seller", services.players().name(owner));
        }

        if (source.scope == null) {
            prepareHistory(session, owner, search);
        } else {
            prepareListings(viewer, session, source, owner, search);
        }
    }

    @Override
    public void render(Player viewer, GuiSession session) {
        draw(viewer, session, entries(viewer, session, LISTING_LIST), layout(session).listingSlots());
    }

    // the entries of the page, then tiles for listings that could still be made in the room left
    @Override
    public List<RenderEntry> entries(Player viewer, GuiSession session, String name) {
        PageResult<?> result = session.attribute(SessionKeys.PAGE_RESULT, PageResult.class);

        if (!name.equals(LISTING_LIST) || result == null || layout(session).listing() == null) {
            return List.of();
        }

        Source source = source(session);
        UUID owner = listOwner(viewer, session, source);
        List<RenderEntry> entries = new ArrayList<>(result.items().size());

        for (Object item : result.items()) {
            RenderEntry entry = switch (item) {
                case Listing listing -> listingEntry(viewer, session, listing);
                case HistoryEntry past -> historyEntry(viewer, session, past, owner);
                default -> null;
            };

            if (entry != null) {
                entries.add(entry);
            }
        }

        if (fixed != null && source.scope != null && owner != null) {
            entries.addAll(availableSlots(session, owner, pageSize(session) - entries.size()));
        }

        return entries;
    }

    // Source

    private Source source(GuiSession session) {
        if (fixed != null) {
            return fixed;
        }

        List<String> chain = session.originChain();

        return chain.isEmpty() ? Source.MARKET : SEARCHABLE.getOrDefault(chain.getLast(), Source.MARKET);
    }

    private @Nullable UUID listOwner(Player viewer, GuiSession session, Source source) {
        return source == Source.MARKET ? null : owner(viewer, session);
    }

    private int pageSize(GuiSession session) {
        return pageSize(session, LISTING_LIST, layout(session).listingSlots());
    }

    // Listings

    private void prepareListings(Player viewer,
                                 GuiSession session,
                                 Source source,
                                 @Nullable UUID owner,
                                 @Nullable String search) {
        Set<ListingScope> scopes = source == Source.ACTIVE
                ? services.listings().activeGridScopes()
                : EnumSet.of(source.scope);
        int pageSize = pageSize(session);

        PageResult<Listing> result = queryClamped(session, page -> services.listings().query(
                listingQuery(session, source.scope, scopes, owner, search, pageSize, page)));

        summarize(
                session,
                result,
                listingQuery(session, source.scope, scopes, owner, search, pageSize, session.page()),
                services.listings()::query,
                services.listings()::facets);

        writeSort(session, ListingOptions.sortDimension(source.scope));

        if (viewer.getUniqueId().equals(owner)) {
            installReclaimFlags(viewer, session, scopes, owner, search);
        }

        if (fixed == Source.ACTIVE && owner != null) {
            writeOtherCounts(session, owner, scopes);
        }
    }

    private ListingQuery listingQuery(GuiSession session,
                                      ListingScope scope,
                                      Set<ListingScope> scopes,
                                      @Nullable UUID owner,
                                      @Nullable String search,
                                      int pageSize,
                                      int page) {
        ListingQuery.Builder query = ListingQuery.builder(scope, pageSize)
                .owner(owner)
                .page(page)
                .sort(order(session, ListingOptions.sortDimension(scope)))
                .search(search);

        scopes.forEach(query::include);

        filter(session, "category").ifPresent(query::category);
        filter(session, "type").map(ListingOptions.TYPES::get).ifPresent(query::listingType);
        filter(session, "economy").ifPresent(query::economy);

        return query.build();
    }

    // "Claim all" and "collect all" show when any of the kinds this screen draws allows it
    private void installReclaimFlags(Player viewer,
                                     GuiSession session,
                                     Set<ListingScope> scopes,
                                     UUID owner,
                                     @Nullable String search) {
        List<Function<String, String>> kinds = Arrays.stream(ReclaimService.ReclaimKind.values())
                .filter(kind -> scopes.contains(kind.scope()))
                .map(kind -> guis.flags().forBulkReclaim(
                        viewer, kind, ListingOptions.reclaimQuery(owner, kind, search)))
                .toList();

        if (!kinds.isEmpty()) {
            session.flagResolver(key -> String.valueOf(
                    kinds.stream().anyMatch(flags -> Boolean.parseBoolean(flags.apply(key)))));
        }
    }

    // %expired_listings% and %storage_listings% on the active screens
    private void writeOtherCounts(GuiSession session, UUID owner, Set<ListingScope> scopes) {
        for (ListingScope scope : ListingScope.values()) {
            if (scope == ListingScope.ACTIVE) {
                continue;
            }

            int count = scopes.contains(scope) ? services.listings().count(owner, scope) : 0;
            session.placeholders().put(slotKind(scope) + "_listings", String.valueOf(count));
        }
    }

    private @Nullable RenderEntry listingEntry(Player viewer, GuiSession session, Listing listing) {
        ListingScope scope = ListingScope.forStatus(listing.info().status());
        Tiered template = template(listingRender(session, scope), null);

        if (template == null) {
            return null;
        }

        return new RenderEntry(
                template,
                listing.displayItem(),
                guis.placeholders().forListing(listing),
                guis.flags().forListing(viewer, scope, listing),
                listing.info().id(),
                slotKind(scope));
    }

    private List<RenderEntry> availableSlots(GuiSession session, UUID owner, int room) {
        LayoutConfig.AvailableSlots available = layout(session).availableSlots();

        if (!available.enabled() || room <= 0) {
            return List.of();
        }

        int max = services.validator().maxActiveListings(owner);
        int count = max < 0
                ? room
                : Math.min(room, Math.max(0, max - services.listings().slotsInUse(owner)));

        RenderEntry tile = new RenderEntry(
                available.template(), null, session.placeholders(), session.flagResolver(), null, SLOT_AVAILABLE);

        return Collections.nCopies(count, tile);
    }

    // History

    private void prepareHistory(GuiSession session, @Nullable UUID owner, @Nullable String search) {
        HistoryQuery.Role role = historyRole(layout(session).listing());
        int pageSize = pageSize(session);

        PageResult<HistoryEntry> result = queryClamped(session, page -> services.history().query(
                historyQuery(session, owner, role, search, pageSize, page)));

        summarize(
                session,
                result,
                historyQuery(session, owner, role, search, pageSize, session.page()),
                services.history()::query,
                services.history()::facets);

        writeSort(session, "history");
    }

    private HistoryQuery historyQuery(GuiSession session,
                                      @Nullable UUID owner,
                                      HistoryQuery.Role role,
                                      @Nullable String search,
                                      int pageSize,
                                      int page) {
        HistoryQuery.Builder query = HistoryQuery.builder(pageSize)
                .player(owner)
                .role(role)
                .page(page)
                .sort(order(session, "history"))
                .search(search);

        filter(session, "category").ifPresent(query::category);
        filter(session, "type").map(ListingOptions.TYPES::get).ifPresent(query::listingType);
        filter(session, "economy").ifPresent(query::economy);

        return query.build();
    }

    private static HistoryQuery.Role historyRole(LayoutConfig.@Nullable ListingRender render) {
        if (render == null) {
            return HistoryQuery.Role.EITHER;
        }

        boolean sale = render.allows(VARIANT_SALE);
        boolean purchase = render.allows(VARIANT_PURCHASE);

        if (sale == purchase) {
            return HistoryQuery.Role.EITHER;
        }

        return sale ? HistoryQuery.Role.SELLER : HistoryQuery.Role.BUYER;
    }

    private @Nullable RenderEntry historyEntry(Player viewer,
                                               GuiSession session,
                                               HistoryEntry entry,
                                               @Nullable UUID owner) {
        String variant = historyVariant(entry, owner);
        Tiered template = template(layout(session).listing(), variant);

        if (template == null) {
            return null;
        }

        return new RenderEntry(
                template,
                entry.displayItem(),
                guis.placeholders().forHistory(entry),
                guis.flags().forHistory(viewer, entry),
                null,
                variant);
    }

    // Filters and sorting

    private String selected(GuiSession session, String attribute, Map<String, String> options) {
        String value = session.attribute(attribute, String.class);

        if (value != null && (value.equals("all") || options.containsKey(value))) {
            return value;
        }

        String first = options.isEmpty() ? "all" : options.keySet().iterator().next();
        session.attribute(attribute, first);

        return first;
    }

    private Optional<String> filter(GuiSession session, String dimension) {
        if (layout(session).filters().isExcluded(dimension)
                || (dimension.equals("economy") && !configs.expansions().economy().multiCurrency())) {
            return Optional.empty();
        }

        String value = selected(session, SessionKeys.filter(dimension), ListingOptions.filters(configs, dimension));

        return value.equals("all") ? Optional.empty() : Optional.of(value);
    }

    private ListingSort order(GuiSession session, String dimension) {
        if (layout(session).sorts().isExcluded(dimension)) {
            return ListingSort.NEWEST;
        }

        return ListingOptions.order(dimension,
                selected(session, SessionKeys.sort(dimension), ListingOptions.sorts(configs, dimension)));
    }

    // Totals, pages and filter counts. Counts ignore the filters themselves
    private <Q extends FilterableQuery<Q>> void summarize(GuiSession session,
                                                          PageResult<?> result,
                                                          Q query,
                                                          Function<Q, PageResult<?>> repository,
                                                          Function<Q, FacetCounts> facets) {
        Q unfiltered = query.withoutCategory().withoutListingType().withoutEconomy();
        long total = unfiltered.equals(query)
                ? result.totalResults()
                : repository.apply(unfiltered).totalResults();

        guis.placeholders().prewarm(result.items());
        session.placeholders().put("current", String.valueOf(result.totalResults()));
        session.placeholders().put("total", String.valueOf(total));
        session.totalPages(result.totalPages());

        writeFilters(session, facets.apply(unfiltered));
    }

    private void writeFilters(GuiSession session, FacetCounts counts) {
        writeFilter(session, "category", counts.byCategory());

        Map<String, Long> types = new HashMap<>();
        ListingOptions.TYPES.forEach((key, type) ->
                types.put(key, counts.byListingType().getOrDefault(type, 0L)));
        writeFilter(session, "type", types);

        if (configs.expansions().economy().multiCurrency()) {
            writeFilter(session, "economy", counts.byEconomy());
        }
    }

    private void writeFilter(GuiSession session, String dimension, Map<String, Long> counts) {
        Map<String, String> options = ListingOptions.filters(configs, dimension);

        Map<String, Long> withAll = new HashMap<>(counts);
        withAll.put("all", counts.values().stream().mapToLong(Long::longValue).sum());

        writeCycler(session, "filter", dimension, options,
                selected(session, SessionKeys.filter(dimension), options), withAll);
    }

    private void writeSort(GuiSession session, String dimension) {
        Map<String, String> options = ListingOptions.sorts(configs, dimension);

        session.attribute(SessionKeys.SORT_DIMENSION, dimension);
        writeCycler(session, "sort", dimension, options,
                selected(session, SessionKeys.sort(dimension), options), null);
    }
}