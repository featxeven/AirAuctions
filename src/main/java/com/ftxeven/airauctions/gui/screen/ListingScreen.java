package com.ftxeven.airauctions.gui.screen;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import com.ftxeven.airauctions.core.gui.render.DynamicRenderer;
import com.ftxeven.airauctions.database.query.PageResult;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.config.LayoutConfig;
import com.ftxeven.airauctions.model.HistoryEntry;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.util.Placeholders;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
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

    // The name a dialog body asks for the featured listing with ('source: listing')
    private static final String LISTING_SOURCE = "listing";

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

        private @Nullable RenderEntry entry() {
            return template != null ? new RenderEntry(template, item, placeholders, flags) : null;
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

        if (featured == null) {
            return;
        }

        RenderEntry entry = featured.entry();

        if (entry != null) {
            drawEntries(viewer, session, List.of(entry));
        }

        drawShulkerContents(session, featured.item());
    }

    @Override
    public final @Nullable RenderEntry entry(Player viewer, GuiSession session, String source) {
        Featured featured = source.equals(LISTING_SOURCE) ? featured(viewer, session) : null;

        return featured != null ? featured.entry() : null;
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

    // Queries the session's page, or the last one when that no longer exists, and keeps the result for 'render'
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

    // Into the listing slots. Returns the slots left over
    protected Iterator<Integer> drawEntries(Player viewer, GuiSession session, List<RenderEntry> entries) {
        return guis.guis().inventories()
                .drawEntries(viewer, session, entries, layout(session).listingSlots().iterator());
    }

    private void drawShulkerContents(GuiSession session, ItemStack item) {
        Set<Integer> shulkerSlots = layout(session).shulkerSlots();

        if (shulkerSlots.isEmpty()
                || !(item.getItemMeta() instanceof BlockStateMeta meta)
                || !(meta.getBlockState() instanceof ShulkerBox shulkerBox)) {
            return;
        }

        Inventory inventory = session.inventory();
        Iterator<Integer> slots = shulkerSlots.iterator();

        for (ItemStack content : shulkerBox.getInventory().getContents()) {
            if (!slots.hasNext()) {
                break;
            }

            int slot = slots.next();

            if (slot >= 0 && slot < inventory.getSize() && content != null && !content.getType().isAir()) {
                inventory.setItem(slot, content.clone());
                session.claim(slot);
            }
        }
    }
}