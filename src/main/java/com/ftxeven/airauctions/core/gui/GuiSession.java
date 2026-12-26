package com.ftxeven.airauctions.core.gui;

import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.GuiConfig;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.ItemConfig;
import com.ftxeven.airauctions.core.gui.dialog.DialogResolver;
import com.ftxeven.airauctions.core.gui.dialog.DialogState;
import com.ftxeven.airauctions.core.gui.inventory.LiveContainer;
import com.ftxeven.airauctions.core.gui.inventory.Surface;
import com.ftxeven.airauctions.core.gui.nav.BackLink;
import com.ftxeven.airauctions.core.gui.nav.ScreenKey;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.util.Cooldowns;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Function;

public final class GuiSession {

    public static final String ATTR_PAGE = "core:page";
    public static final String ATTR_TOTAL_PAGES = "core:total-pages";
    public static final String ATTR_TARGET = "core:target";
    public static final String ATTR_NAV_BACK = "core:nav-back";

    // Keys with this prefix say WHAT a screen shows, so they belong to that screen only.
    public static final String ARGUMENT_PREFIX = "arg:";

    // The page numbers of the screen this one was reached from. An argument, so that going back restores it
    public static final String ATTR_ORIGIN_PAGINATION = ARGUMENT_PREFIX + "core:origin-pagination";

    private static final int MAX_ANCESTOR_CHAIN = 6;

    private final UUID viewer;
    private final GuiConfig baseDefinition;
    private final GuiSettings.Renderer renderer;
    private GuiConfig shown;
    private int shownPage = -1;
    private Surface surface;
    private @Nullable Component title;
    private final DialogState dialog = new DialogState();
    private final Map<String, String> placeholders;
    private Function<String, String> flagResolver;
    private Map<Integer, ItemConfig> slotIndex = Map.of();
    private final Map<String, Object> attributes = new HashMap<>();
    private final long openTick;
    private final List<String> originChain;

    private final Cooldowns<String> cooldowns = new Cooldowns<>();
    private long lastAnyClickAt = 0;

    private final Map<Integer, DynamicSlot> dynamicSlots = new HashMap<>();
    private final Set<Integer> claimedSlots = new HashSet<>();

    private volatile boolean active = true;
    private volatile boolean awaitingPrompt = false;
    private @Nullable ScheduledTask refreshTask;
    private @Nullable ScheduledTask animationTask;
    private @Nullable LiveContainer liveContainer;

    public GuiSession(UUID viewer,
                      GuiConfig definition,
                      GuiSettings.Renderer renderer,
                      Map<String, String> placeholders,
                      Function<String, String> flagResolver,
                      long openTick,
                      List<String> originChain
    ) {
        this.viewer = viewer;
        this.baseDefinition = definition;
        this.renderer = renderer;
        this.shown = definition;
        this.placeholders = placeholders;
        this.flagResolver = flagResolver;
        this.openTick = openTick;
        this.originChain = List.copyOf(originChain);
    }

    public GuiSettings.Renderer renderer() {
        return renderer;
    }

    public void surface(Surface surface) {
        this.surface = surface;
    }

    // the title the client is showing
    public @Nullable Component title() {
        return title;
    }

    public void title(Component title) {
        this.title = title;
    }

    public DialogState dialog() {
        return dialog;
    }

    public void dynamicSlot(int slot,
                            String key,
                            Map<String, String> placeholders,
                            Items.Resolved resolved,
                            @Nullable String entryId,
                            @Nullable String kind
    ) {
        dynamicSlots.put(slot, new DynamicSlot(key, placeholders, resolved, entryId, kind));
    }

    public @Nullable DynamicSlot dynamicSlot(int slot) {
        return dynamicSlots.get(slot);
    }

    public void clearDynamicSlots() {
        dynamicSlots.clear();
    }

    public void claim(int slot) {
        claimedSlots.add(slot);
    }

    public void clearClaims() {
        claimedSlots.clear();
    }

    // slots a dynamic entry or a claim has taken over from the configured item
    public boolean covered(int slot) {
        return dynamicSlots.containsKey(slot) || claimedSlots.contains(slot);
    }

    public record DynamicSlot(String key,
                              Map<String, String> placeholders,
                              Items.Resolved resolved,
                              @Nullable String entryId,
                              @Nullable String kind
    ) {
    }

    // Live container

    public void attachLiveContainer(LiveContainer liveContainer) {
        this.liveContainer = liveContainer;
    }

    public @Nullable LiveContainer liveContainer() {
        return liveContainer;
    }

    // writes what the window holds back to where it came from
    public void settle() {
        if (liveContainer != null) {
            liveContainer.reconcile(this);
        }
    }

    private void showPage() {
        int page = page();

        if (page == shownPage) {
            return;
        }

        shown = baseDefinition.forPage(page);
        slotIndex = buildSlotIndex(shown);
        shownPage = page;
    }

    private static Map<Integer, ItemConfig> buildSlotIndex(GuiConfig definition) {
        Map<Integer, ItemConfig> index = new HashMap<>();

        for (ItemConfig item : definition.items().values()) {
            for (int slot : item.slots()) {
                index.put(slot, item);
            }
        }

        return Map.copyOf(index);
    }

    public UUID viewer() {
        return viewer;
    }

    public GuiConfig definition() {
        showPage();
        return shown;
    }

    public GuiConfig baseDefinition() {
        return baseDefinition;
    }

    public Surface surface() {
        return surface;
    }

    // whether 'inventory' is the window this session is drawn on
    public boolean owns(Inventory inventory) {
        return surface != null && surface.getInventory().equals(inventory);
    }

    public Map<String, String> placeholders() {
        return placeholders;
    }

    public Function<String, String> flagResolver() {
        return flagResolver;
    }

    public void flagResolver(Function<String, String> flagResolver) {
        this.flagResolver = flagResolver;
    }

    public @Nullable ItemConfig itemAt(int slot) {
        if (claimedSlots.contains(slot)) {
            return null;
        }

        showPage();
        return slotIndex.get(slot);
    }

    public @Nullable ScheduledTask refreshTask() {
        return refreshTask;
    }

    public void refreshTask(@Nullable ScheduledTask task) {
        this.refreshTask = task;
    }

    public @Nullable ScheduledTask animationTask() {
        return animationTask;
    }

    public void animationTask(@Nullable ScheduledTask task) {
        this.animationTask = task;
    }

    public long openTick() {
        return openTick;
    }

    public List<String> originChain() {
        return originChain;
    }

    public List<String> forwardChain() {
        return forwardChain(baseDefinition.id());
    }

    public List<String> forwardChain(String tail) {
        List<String> extended = new ArrayList<>(originChain.size() + 1);

        extended.addAll(originChain);
        extended.add(tail);

        int overflow = extended.size() - MAX_ANCESTOR_CHAIN;

        return overflow > 0
                ? List.copyOf(extended.subList(overflow, extended.size()))
                : List.copyOf(extended);
    }

    public boolean active() {
        return active;
    }

    public void deactivate() {
        settle();
        active = false;

        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }

        if (animationTask != null) {
            animationTask.cancel();
            animationTask = null;
        }

        if (liveContainer != null) {
            liveContainer.close();
            liveContainer = null;
        }
    }

    // true while this session's screen is closed to make room for a chat/dialog/sign prompt
    public boolean awaitingPrompt() {
        return awaitingPrompt;
    }

    public void awaitingPrompt(boolean awaitingPrompt) {
        this.awaitingPrompt = awaitingPrompt;
    }

    // Generic attribute bag

    public void attribute(String key,
                          Object value) {
        attributes.put(key, value);
    }

    @SuppressWarnings("unchecked")
    public <T> @Nullable T attribute(String key,
                                     Class<T> type) {
        Object value = attributes.get(key);
        return type.isInstance(value) ? (T) value : null;
    }

    // Every currently-set String-valued attribute
    public Map<String, String> stringAttributes() {
        Map<String, String> strings = new LinkedHashMap<>();

        attributes.forEach((key, value) -> {
            if (value instanceof String text && !key.startsWith(ARGUMENT_PREFIX)) {
                strings.put(key, text);
            }
        });

        return strings;
    }

    public BackLink backLink() {
        Map<String, Object> arguments = new LinkedHashMap<>();

        attributes.forEach((key, value) -> {
            if (key.startsWith(ARGUMENT_PREFIX) && value != null) {
                arguments.put(key, value);
            }
        });

        return new BackLink(screenKey(), originChain, flagResolver, arguments, navBack());
    }

    // Pagination

    // what a screen shows as %page% of %pages%
    public record Pagination(int page,
                             int pages) {

        public static final Pagination SINGLE = new Pagination(1, 1);
    }

    // how many entries of the list 'name' one page holds: the 'slots' an inventory has for it, or the places the
    // dialog repeats for it
    public int pageSize(String name,
                        int slots) {
        if (renderer == GuiSettings.Renderer.INVENTORY) {
            return slots;
        }

        DialogConfig config = baseDefinition.dialog();

        return config != null ? DialogResolver.places(config, name) : 0;
    }

    public int page() {
        Integer page = attribute(ATTR_PAGE, Integer.class);
        return page != null ? limited(page) : 1;
    }

    public void page(int page) {
        attribute(ATTR_PAGE, limited(page));
    }

    public int totalPages() {
        Integer totalPages = attribute(ATTR_TOTAL_PAGES, Integer.class);
        return totalPages != null ? Math.max(1, totalPages) : 1;
    }

    public void totalPages(int totalPages) {
        attribute(ATTR_TOTAL_PAGES, limited(totalPages));
    }

    // at least 1, and no more than the 'pages' setting allows
    private int limited(int pages) {
        int limit = baseDefinition.settings().pageLimit(renderer);
        return Math.max(1, limit > 0 ? Math.min(pages, limit) : pages);
    }

    public Pagination pagination() {
        if (attribute(ATTR_TOTAL_PAGES, Integer.class) != null) {
            return new Pagination(page(), totalPages());
        }

        Pagination origin = attribute(ATTR_ORIGIN_PAGINATION, Pagination.class);

        return origin != null ? origin : Pagination.SINGLE;
    }

    // Screen identity / navigation

    // Whose data this screen is showing, when that's meaningful.
    public @Nullable UUID target() {
        return attribute(ATTR_TARGET, UUID.class);
    }

    public @Nullable BackLink navBack() {
        return attribute(ATTR_NAV_BACK, BackLink.class);
    }

    public ScreenKey screenKey() {
        return new ScreenKey(baseDefinition.id(), target());
    }

    public boolean passesGlobalFloor(long nowMillis) {
        if (nowMillis - lastAnyClickAt < 50) {
            return false;
        }

        lastAnyClickAt = nowMillis;
        return true;
    }

    public double checkAndStartCooldown(String itemKey,
                                        double cooldown) {
        return cooldowns.checkAndStart(itemKey, cooldown);
    }

    void inheritCooldowns(GuiSession previous) {
        this.cooldowns.mergeFrom(previous.cooldowns);
        this.lastAnyClickAt = previous.lastAnyClickAt;
    }

    void inheritRuntimeState(GuiSession previous) {
        this.attributes.putAll(previous.attributes);
        inheritCooldowns(previous);
    }
}