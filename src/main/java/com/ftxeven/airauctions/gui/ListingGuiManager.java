package com.ftxeven.airauctions.gui;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.animation.AnimationManager;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.render.DynamicRenderer;
import com.ftxeven.airauctions.core.hook.HookRegistry;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.gui.action.ListingActions;
import com.ftxeven.airauctions.gui.config.LayoutConfig;
import com.ftxeven.airauctions.gui.config.Layouts;
import com.ftxeven.airauctions.gui.render.ListingFlags;
import com.ftxeven.airauctions.gui.render.ListingPlaceholders;
import com.ftxeven.airauctions.gui.render.PlayerHeadResolver;
import com.ftxeven.airauctions.gui.screen.AmountScreen;
import com.ftxeven.airauctions.gui.screen.BrowseScreen;
import com.ftxeven.airauctions.gui.screen.ConfirmScreen;
import com.ftxeven.airauctions.gui.screen.DraftScreen;
import com.ftxeven.airauctions.gui.screen.PreviewScreen;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.service.Denial;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Map;

public final class ListingGuiManager {

    private final GuiManager guis;
    private final ServiceManager services;
    private final ConfigManager configs;
    private final Messenger messenger;
    private final Layouts layouts;
    private final ListingPlaceholders placeholders;
    private final ListingFlags flags;

    private ListingGuiManager(GuiManager guis,
                              ServiceManager services,
                              ConfigManager configs,
                              Messenger messenger) {
        this.guis = guis;
        this.services = services;
        this.configs = configs;
        this.messenger = messenger;
        this.layouts = new Layouts(guis);
        this.placeholders = new ListingPlaceholders(configs, services);
        this.flags = new ListingFlags(this);
    }

    public static @Nullable ListingGuiManager create(JavaPlugin plugin,
                                                     Messenger messenger,
                                                     ConfigManager configs,
                                                     HookRegistry hooks,
                                                     ServiceManager services,
                                                     AnimationManager animations) {
        // GUI actions only ask who is online ('to:<name|@a>'), which never sends a command message
        Targets targets = new Targets(
                name -> services.players().findByName(name)
                        .map(data -> new Targets.Known(data.uuid(), data.name())),
                () -> Map.of(Targets.Selector.ALL, Targets.Selector.ALL.fallback()),
                null);

        GuiManager guis = GuiManager.builder(plugin, messenger, animations, targets)
                .hooks(hooks)
                .heads(new PlayerHeadResolver(services.players()))
                .players(name -> services.players().findByName(name).map(PlayerData::uuid).orElse(null))
                .cooldownFormatter(seconds -> TimeFormatter.duration(
                        Duration.ofSeconds(Math.max(1L, (long) Math.ceil(seconds))),
                        configs.main().formatting(),
                        configs.lang()))
                .layoutReplaceKeys(LayoutConfig.TEMPLATE_BLOCKS)
                .build();

        if (guis == null) {
            return null;
        }

        guis.onStaleClick((viewer, session) ->
                services.notices().send(viewer, Denial.UNAVAILABLE, session.placeholders()));

        ListingGuiManager manager = new ListingGuiManager(guis, services, configs, messenger);

        manager.layouts.load();
        ListingActions.register(manager);
        manager.registerScreens();

        return manager;
    }

    private void registerScreens() {
        screen(BrowseScreen.of(this, BrowseScreen.Source.MARKET), GuiIds.MARKET);
        screen(BrowseScreen.of(this, BrowseScreen.Source.ACTIVE), GuiIds.PLAYER_ACTIVE, GuiIds.TARGET_ACTIVE);
        screen(BrowseScreen.of(this, BrowseScreen.Source.EXPIRED), GuiIds.PLAYER_EXPIRED, GuiIds.TARGET_EXPIRED);
        screen(BrowseScreen.of(this, BrowseScreen.Source.STORAGE), GuiIds.PLAYER_STORAGE, GuiIds.TARGET_STORAGE);
        screen(BrowseScreen.of(this, BrowseScreen.Source.HISTORY), GuiIds.PLAYER_HISTORY, GuiIds.TARGET_HISTORY);
        screen(BrowseScreen.search(this), GuiIds.SEARCH);

        screen(new PreviewScreen(this, false), GuiIds.VIEW_SHULKER);
        screen(new PreviewScreen(this, true), GuiIds.VIEW_BID);

        screen(new DraftScreen(this), GuiIds.AUCTION_DRAFT, GuiIds.BID_DRAFT);
        screen(new AmountScreen.Buy(this), GuiIds.BUY_AMOUNT);
        screen(new AmountScreen.Offer(this), GuiIds.PLACE_BID);

        ConfirmScreen confirm = new ConfirmScreen(this);
        screen(confirm, GuiIds.BUY, GuiIds.BUY_SHULKER, GuiIds.CANCEL, GuiIds.DELETE);

        for (ReclaimService.ReclaimKind kind : ReclaimService.ReclaimKind.values()) {
            screen(confirm, GuiIds.confirm(kind), GuiIds.confirmAll(kind));
        }
    }

    private void screen(DynamicRenderer renderer, String... ids) {
        for (String id : ids) {
            guis.dynamicRenderer(id, renderer);
        }
    }

    public boolean isEnabled(String guiId) {
        return guis.definition(guiId)
                .map(gui -> gui.settings().enabled())
                .orElse(false);
    }

    public GuiManager guis() {
        return guis;
    }

    public ServiceManager services() {
        return services;
    }

    public ConfigManager configs() {
        return configs;
    }

    public Messenger messenger() {
        return messenger;
    }

    public Layouts layouts() {
        return layouts;
    }

    public ListingFlags flags() {
        return flags;
    }

    public ListingPlaceholders placeholders() {
        return placeholders;
    }

    public boolean reload() {
        boolean loaded = guis.reload();
        layouts.reload();
        return loaded;
    }

    public void shutdown() {
        guis.shutdown();
    }
}