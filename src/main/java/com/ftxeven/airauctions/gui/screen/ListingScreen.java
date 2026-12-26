package com.ftxeven.airauctions.gui.screen;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import com.ftxeven.airauctions.core.gui.render.DynamicRenderer;
import com.ftxeven.airauctions.core.message.Placeholders;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.config.LayoutConfig;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.ServiceManager;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.jetbrains.annotations.Nullable;

import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;

// What every auction screen shares
public abstract class ListingScreen implements DynamicRenderer {

    protected static final String VARIANT_SALE = "sale";
    protected static final String VARIANT_PURCHASE = "purchase";

    // the names of the screens' lists, as a dialog writes them in 'source'
    protected static final String LISTING_LIST = "listing";
    protected static final String BIDDER_LIST = "bidder";

    protected final ListingGuiManager guis;
    protected final ServiceManager services;
    protected final ConfigManager configs;

    protected ListingScreen(ListingGuiManager guis) {
        this.guis = guis;
        this.services = guis.services();
        this.configs = guis.configs();
    }

    // The one item a screen is about. 'template' is null when the layout draws none
    protected record Featured(@Nullable Tiered template,
                              ItemStack item,
                              Map<String, String> placeholders,
                              Function<String, String> flags) {

        private List<RenderEntry> entries() {
            return template != null
                    ? List.of(new RenderEntry(template, item, placeholders, flags, placeholders.get("id"), null))
                    : List.of();
        }
    }

    // Null on a screen that isn't about one item
    protected @Nullable Featured featured(Player viewer, GuiSession session) {
        return null;
    }

    // The featured item in the listing slots, with a shulker box's contents in the shulker slots
    @Override
    public void render(Player viewer, GuiSession session) {
        Featured featured = featured(viewer, session);

        if (featured != null) {
            draw(viewer, session, featured.entries(), layout(session).listingSlots());
            drawShulkerContents(session, featured.item());
        }
    }

    @Override
    public List<RenderEntry> entries(Player viewer, GuiSession session, String name) {
        Featured featured = name.equals(LISTING_LIST) ? featured(viewer, session) : null;

        return featured != null ? featured.entries() : List.of();
    }

    protected LayoutConfig layout(GuiSession session) {
        return guis.layouts().of(session.definition());
    }

    protected LayoutConfig.@Nullable ListingRender listingRender(GuiSession session, @Nullable ListingScope scope) {
        return guis.layouts().forListing(session, scope).listing();
    }

    protected static @Nullable Tiered template(LayoutConfig.@Nullable ListingRender render,
                                               @Nullable String variant) {
        return render != null ? render.forType(variant) : null;
    }

    // whose listings the screen shows: the target's on a target/ screen, otherwise the viewer's own
    protected UUID owner(Player viewer, GuiSession session) {
        UUID target = session.target();
        return target != null ? target : viewer.getUniqueId();
    }

    protected static String slotKind(ListingScope scope) {
        return scope.name().toLowerCase(Locale.ROOT);
    }

    protected static String historyVariant(HistoryEntry entry, @Nullable UUID owner) {
        return entry.info().buyer().equals(owner) ? VARIANT_PURCHASE : VARIANT_SALE;
    }

    // The one listing a screen is about

    protected @Nullable Listing resolveTargetListing(Player viewer, GuiSession session) {
        String id = session.attribute(SessionKeys.LISTING_ID, String.class);
        Listing listing = id != null ? services.listings().find(id).orElse(null) : null;
        ListingScope scope = listing != null ? services.listings().resolveScope(listing).orElse(null) : null;

        if (scope == null) {
            listing = null;
        }

        session.attribute(SessionKeys.LISTING, listing);
        session.attribute(SessionKeys.SCOPE, scope);
        session.flagResolver(guis.flags().forListing(viewer, scope, listing));

        if (listing != null) {
            session.placeholders().putAll(guis.placeholders().forListing(listing));
        }

        return listing;
    }

    protected @Nullable Listing targetListing(GuiSession session) {
        return session.attribute(SessionKeys.LISTING, Listing.class);
    }

    protected @Nullable ListingScope targetScope(GuiSession session) {
        return session.attribute(SessionKeys.SCOPE, ListingScope.class);
    }

    // Pages

    // how many entries of the list 'name' a page holds: an inventory has 'slots' for it, a dialog its repeats
    protected int pageSize(GuiSession session, String name, Set<Integer> slots) {
        return Math.max(1, session.pageSize(name, slots.size()));
    }

    // Queries the session's page, or the last one when that no longer exists, and keeps the result for drawing
    protected <T> PageResult<T> queryClamped(GuiSession session, IntFunction<PageResult<T>> query) {
        int page = Math.max(1, session.page());
        PageResult<T> result = query.apply(page);
        int pages = Math.max(1, result.totalPages());

        if (page > pages) {
            page = pages;
            result = query.apply(page);
        }

        session.page(page);
        session.attribute(SessionKeys.PAGE_RESULT, result);

        return result;
    }

    // Writes %<kind>_<DIMENSION>%, and the same with '_id' and '_list'. 'kind' is "filter" or "sort"
    protected void writeCycler(GuiSession session,
                               String kind,
                               String dimension,
                               Map<String, String> options,
                               String selected,
                               @Nullable Map<String, Long> counts) {
        if (options.isEmpty()) {
            return;
        }

        boolean filter = kind.equals("filter");
        LayoutConfig.Cycler cycler = filter ? layout(session).filters() : layout(session).sorts();
        LayoutConfig.Cycler.Format format = cycler.format(dimension, filter
                ? LayoutConfig.Cycler.Format.FILTER_DEFAULT
                : LayoutConfig.Cycler.Format.SORT_DEFAULT);

        StringJoiner list = new StringJoiner("\n");

        options.forEach((id, name) -> {
            long count = counts != null ? counts.getOrDefault(id, 0L) : 0L;
            String line = id.equals(selected) ? format.selected() : format.unselected();

            list.add(Placeholders.apply(null, line, Map.of("name", name, "count", String.valueOf(count))));
        });

        String key = kind + "_" + dimension.toUpperCase(Locale.ROOT);
        Map<String, String> placeholders = session.placeholders();

        placeholders.put(key, options.getOrDefault(selected, selected));
        placeholders.put(key + "_id", selected);
        placeholders.put(key + "_list", list.toString());
    }

    // Drawing

    protected void draw(Player viewer,
                        GuiSession session,
                        List<RenderEntry> entries,
                        Set<Integer> slots) {
        guis.guis().inventories().drawEntries(viewer, session, entries, slots.iterator());
    }

    private void drawShulkerContents(GuiSession session, ItemStack item) {
        Set<Integer> slots = layout(session).shulkerSlots();

        if (slots.isEmpty()
                || !(item.getItemMeta() instanceof BlockStateMeta meta)
                || !(meta.getBlockState() instanceof ShulkerBox shulker)) {
            return;
        }

        Iterator<Integer> free = slots.iterator();

        for (ItemStack content : shulker.getInventory().getContents()) {
            if (!free.hasNext()) {
                break;
            }

            int slot = free.next();

            if (content != null && !content.getType().isAir() && session.surface().contains(slot)) {
                session.surface().set(slot, content.clone());
                session.claim(slot);
            }
        }
    }
}