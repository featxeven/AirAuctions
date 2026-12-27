package com.ftxeven.airauctions.core.gui;

import com.ftxeven.airauctions.core.animation.AnimationManager;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.core.gui.action.BuiltinActions;
import com.ftxeven.airauctions.core.gui.config.GuiConfig;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.SharedConfig;
import com.ftxeven.airauctions.core.gui.dialog.*;
import com.ftxeven.airauctions.core.gui.dialog.canvas.CanvasPack;
import com.ftxeven.airauctions.core.gui.inventory.InventoryClickHandler;
import com.ftxeven.airauctions.core.gui.inventory.InventoryView;
import com.ftxeven.airauctions.core.gui.inventory.PlayerInventoryMask;
import com.ftxeven.airauctions.core.gui.load.ConfigReader;
import com.ftxeven.airauctions.core.gui.load.GuiLoader;
import com.ftxeven.airauctions.core.gui.nav.BackLink;
import com.ftxeven.airauctions.core.gui.nav.Navigation;
import com.ftxeven.airauctions.core.gui.nav.ScreenMemory;
import com.ftxeven.airauctions.core.gui.nav.ScreenState;
import com.ftxeven.airauctions.core.gui.prompt.Prompts;
import com.ftxeven.airauctions.core.gui.render.DynamicRenderer;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.gui.render.MaterialResolver;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.core.util.Scheduler;
import io.papermc.paper.dialog.DialogResponseView;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;
import java.util.logging.Logger;

public final class GuiManager {

    private final Logger logger;
    private final GuiLoader loader;
    private final Prompts prompts;
    private final Messenger messenger;
    private final AnimationManager animations;
    private final Function<String, UUID> players;
    private final Predicate<Player> dialogSupport;
    private final DoubleFunction<String> cooldownFormatter;

    private final ConditionEvaluator conditions;
    private final Actions actions;
    private final Items items;
    private final CanvasPack canvasPack;
    private final ScreenMemory memory = new ScreenMemory();
    private final Map<UUID, GuiSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, DynamicRenderer> renderers = new ConcurrentHashMap<>();
    private volatile BiConsumer<Player, GuiSession> staleClickHandler = (viewer, session) -> {
    };

    private final PlayerInventoryMask inventoryMask;
    private final InventoryView inventories;
    private final DialogView dialogs;
    private final InventoryClickHandler inventoryClicks;
    private final DialogClickHandler dialogClicks;

    private GuiManager(Builder builder,
                       GuiLoader loader,
                       Prompts prompts,
                       ConditionEvaluator conditions,
                       Actions actions) {
        this.logger = builder.plugin.getLogger();
        this.loader = loader;
        this.prompts = prompts;
        this.conditions = conditions;
        this.actions = actions;
        this.messenger = builder.messenger;
        this.animations = builder.animations;
        this.players = builder.players;
        this.dialogSupport = builder.dialogSupport;
        this.cooldownFormatter = builder.cooldownFormatter;

        Consumer<String> warn = message -> loader.reader().warn(message); // once per load

        MaterialResolver materials = new MaterialResolver(builder.hooks, builder.heads, warn);
        this.items = new Items(conditions, materials, messenger, animations, warn);
        this.canvasPack = new CanvasPack(builder.plugin, materials, warn);

        this.inventoryMask = PlayerInventoryMask.create();
        this.inventories = new InventoryView(this, items, messenger, inventoryMask);
        this.dialogs = new DialogView(
                this,
                new DialogResolver(conditions, items, warn),
                new DialogBuilder(messenger, items, canvasPack, warn),
                builder.plugin.getName().toLowerCase(Locale.ROOT),
                warn
        );
        this.inventoryClicks = new InventoryClickHandler(this, inventories, items, actions);
        this.dialogClicks = new DialogClickHandler(this, dialogs, actions, logger);

        writeCanvasPack();
    }

    public static Builder builder(JavaPlugin plugin,
                                  Messenger messenger,
                                  AnimationManager animations,
                                  Targets targets) {
        return new Builder(plugin, messenger, animations, targets);
    }

    // Opening

    public void open(Player viewer,
                     String guiId,
                     Map<String, String> placeholders,
                     OpenOptions options) {
        loader.get(guiId).ifPresentOrElse(
                definition -> open(viewer, definition, placeholders, options),
                () -> logger.warning("Tried to open unknown GUI '" + guiId + "' for " + viewer.getName()));
    }

    // What everything else funnels into
    public void open(Player viewer,
                     GuiConfig definition,
                     Map<String, String> placeholders,
                     OpenOptions options) {
        UUID uuid = viewer.getUniqueId();
        GuiSession previous = sessions.get(uuid);

        // what was put into a live container is written back before the next screen reads anything
        if (previous != null) {
            previous.settle();
        }

        boolean reopen = options.kind() == OpenOptions.Kind.REOPEN && previous != null;
        boolean entry = options.kind() == OpenOptions.Kind.ENTRY;

        List<String> originChain = reopen ? previous.originChain() : options.ancestorChain();
        GuiConfig reachable = reachable(viewer, definition, originChain);

        if (reachable == null) {
            return;
        }

        GuiConfig effective = reachable.effective(originChain);
        GuiSettings.Renderer renderer = unshowable(viewer, effective.settings())
                ? GuiSettings.Renderer.INVENTORY
                : effective.settings().renderer();

        if (renderer == GuiSettings.Renderer.INVENTORY && effective.settings().inventory().rows() < 1) {
            logger.warning("GUI '" + effective.id() + "' can't be shown to " + viewer.getName()
                    + ": it is a dialog their client can't show, and it has no 'fallback' GUI or items to show instead");
            return;
        }

        // a new entry ends the old history, along with anything still waiting to be typed
        if (previous != null && entry) {
            memory.forget(uuid);
            prompts.disconnect(uuid);
        }

        GuiSession session = new GuiSession(
                uuid,
                effective,
                renderer,
                // copied, as the session writes into it and a caller may pass Map.of(). A reopen keeps the map, so an
                // action chain that is still running sees the new values
                reopen ? placeholders : new LinkedHashMap<>(placeholders),
                options.flagResolver(),
                reopen ? previous.openTick() : animations.currentTick(),
                originChain
        );

        if (reopen) {
            session.inheritRuntimeState(previous);
        } else if (previous != null) {
            session.inheritCooldowns(previous);
        }

        options.attributes().forEach(session::attribute);

        BackLink back = session.navBack();
        session.placeholders().put("previous_gui", back != null ? back.screen().guiId() : "null");
        session.placeholders().put("gui", session.definition().id());

        prepare(viewer, session);
        sessions.put(uuid, session);

        if (previous != null) {
            previous.deactivate();

            if (entry) {
                view(previous).closed(viewer, previous);
            }
        }

        // a close action may have taken the viewer somewhere else already
        if (sessions.get(uuid) != session) {
            return;
        }

        if (!view(session).open(viewer, session, previous, entry)) {
            end(viewer, false);
        }
    }

    // [back]
    public void openBack(Player viewer) {
        Navigation.back(this, viewer);
    }

    private boolean unshowable(Player viewer, GuiSettings settings) {
        return settings.renderer() == GuiSettings.Renderer.DIALOG && !supportsDialogs(viewer);
    }

    // 'definition', or the 'fallback' chain's answer for a client that can't show it. Null when the chain loops
    private @Nullable GuiConfig reachable(Player viewer,
                                          GuiConfig definition,
                                          List<String> originChain) {
        Set<String> visited = new HashSet<>();
        GuiConfig current = definition;

        while (visited.add(current.id())) {
            GuiSettings settings = current.effective(originChain).settings();

            if (!unshowable(viewer, settings) || settings.fallback() == null) {
                return current;
            }

            Optional<GuiConfig> fallback = loader.get(settings.fallback());

            if (fallback.isEmpty()) {
                return current; // Warned about on load: its own items are the fallback
            }

            current = fallback.get();
        }

        logger.warning("The fallback GUIs of '" + definition.id() + "' lead back to themselves, it can't be shown to "
                + viewer.getName());
        return null;
    }

    // Drawing

    // Shared by both renderers before either shows anything: page count and pagination placeholders
    public void prepare(Player viewer,
                        GuiSession session) {
        // a screen that holds a list counts its own pages, any other GUI has as many as 'pages' says
        int fixedPages = session.baseDefinition().settings().pageLimit(session.renderer());

        if (fixedPages > 1) {
            session.totalPages(fixedPages);
        }

        DynamicRenderer dynamic = dynamicRenderer(session.definition().id());

        if (dynamic != null) {
            dynamic.prepare(viewer, session);
        }

        session.page(Math.min(session.page(), session.totalPages()));

        GuiSession.Pagination shown = session.pagination();

        Map<String, String> placeholders = session.placeholders();
        placeholders.put("page", String.valueOf(shown.page()));
        placeholders.put("pages", String.valueOf(shown.pages()));
        placeholders.put("has_previous_page", String.valueOf(shown.page() > 1));
        placeholders.put("has_next_page", String.valueOf(shown.page() < shown.pages()));
    }

    // [refresh]
    public void refresh(Player viewer) {
        GuiSession session = session(viewer);

        if (session != null && !session.awaitingPrompt()) {
            view(session).redraw(viewer, session, false);
        }
    }

    public void redrawIfCurrent(Player viewer,
                                GuiSession session) {
        if (session(viewer) == session && view(session).redrawsAfterActions()) {
            refresh(viewer);
        }
    }

    // takes the screen away without ending the session
    public void pauseForPrompt(Player viewer) {
        GuiSession session = session(viewer);

        if (session != null) {
            session.awaitingPrompt(true);
            view(session).dismiss(viewer, session);
        }
    }

    public void resume(Player viewer) {
        GuiSession session = session(viewer);

        if (session != null && session.awaitingPrompt()) {
            session.awaitingPrompt(false);
            view(session).redraw(viewer, session, true);
        }
    }

    // Closing

    // [close]
    public void close(Player viewer) {
        end(viewer, true);
    }

    public void disconnect(UUID uuid) {
        remove(uuid);
        memory.forget(uuid);
        prompts.disconnect(uuid);
    }

    // each player is closed on their own thread, as Folia requires
    public void closeAll() {
        for (UUID uuid : List.copyOf(sessions.keySet())) {
            Player player = Bukkit.getPlayer(uuid);

            if (player == null
                    || Scheduler.runEntity(player, () -> close(player), () -> disconnect(uuid)) == null) {
                disconnect(uuid);
            }
        }
    }

    public void shutdown() {
        inventoryMask.shutdown();

        for (UUID uuid : List.copyOf(sessions.keySet())) {
            GuiSession session = remove(uuid);
            Player viewer = Bukkit.getPlayer(uuid);

            if (session != null && viewer != null) {
                inventories.restore(viewer, session);
            }
        }
    }

    private @Nullable GuiSession remove(UUID uuid) {
        GuiSession session = sessions.remove(uuid);

        if (session != null) {
            session.deactivate();
        }

        return session;
    }

    private void end(Player viewer,
                     boolean dismiss) {
        UUID uuid = viewer.getUniqueId();
        GuiSession session = remove(uuid);

        if (session == null) {
            return;
        }

        view(session).closed(viewer, session);

        // a close action opened something else: the rest would take that away again
        if (sessions.containsKey(uuid)) {
            return;
        }

        if (dismiss) {
            view(session).dismiss(viewer, session);
        }

        memory.forget(uuid);
        prompts.disconnect(uuid);
    }

    // Events

    public void handleInventoryClick(InventoryClickEvent event,
                                     Player viewer) {
        inventoryClicks.handle(event, viewer);
    }

    public void handleInventoryDrag(InventoryDragEvent event,
                                    Player viewer) {
        inventoryClicks.drag(event, viewer);
    }

    public void handleDialogClick(Player viewer,
                                  Key key,
                                  @Nullable DialogResponseView response) {
        dialogClicks.handle(viewer, key, response);
    }

    public void handleInventoryClose(Player viewer,
                                     Inventory closed) {
        // whatever the current session is: the closed window may belong to an older one
        inventories.release(viewer, closed);

        GuiSession session = session(viewer);

        // ignores other inventories, and the close that a prompt causes
        if (session != null && session.owns(closed) && !session.awaitingPrompt()) {
            end(viewer, false);
        }
    }

    // Services

    public void remember(Player viewer,
                         GuiSession session) {
        memory.recordLive(viewer.getUniqueId(), session.screenKey(), ScreenState.liveStateOf(session));
    }

    // Starts the cooldown when the click may run, and tells the viewer how long is left when it may not
    public boolean coolingDown(Player viewer,
                               GuiSession session,
                               String key,
                               double seconds,
                               @Nullable String message) {
        double remaining = session.checkAndStartCooldown(key, seconds);

        if (remaining <= 0) {
            return false;
        }

        if (message != null) {
            messenger.send(viewer, Message.of(List.of(message), Map.of("timeout", cooldownFormatter.apply(remaining))));
        }

        return true;
    }

    // 'display' is what messages are written with

    public ActionContext context(Player viewer,
                                 GuiSession session,
                                 String itemKey,
                                 Map<String, String> placeholders,
                                 Function<String, String> flagResolver) {
        return new ActionContext(viewer, session, this, placeholders, placeholders, flagResolver, itemKey);
    }

    // Host API

    public GuiManager dynamicRenderer(String guiId,
                                      DynamicRenderer renderer) {
        renderers.put(guiId, renderer);
        return this;
    }

    public @Nullable DynamicRenderer dynamicRenderer(String guiId) {
        return renderers.get(guiId);
    }

    // fires when a clicked dynamic entry is gone by the time its screen is brought up to date
    public GuiManager onStaleClick(BiConsumer<Player, GuiSession> handler) {
        this.staleClickHandler = handler;
        return this;
    }

    public void staleClick(Player viewer, GuiSession session) {
        staleClickHandler.accept(viewer, session);
    }

    public boolean reload() {
        boolean guisOk = loader.reload();
        boolean promptsOk = prompts.load(loader.shared());

        writeCanvasPack();
        closeAll();

        return guisOk && promptsOk;
    }

    public @Nullable GuiSession session(Player viewer) {
        return sessions.get(viewer.getUniqueId());
    }

    public @Nullable UUID resolvePlayerName(String name) {
        return players.apply(name);
    }

    public boolean supportsDialogs(Player viewer) {
        return dialogSupport.test(viewer);
    }

    public Set<String> ids() {
        return loader.all().keySet();
    }

    public Optional<GuiConfig> definition(String guiId) {
        return loader.get(guiId);
    }

    public SharedConfig shared() {
        return loader.shared();
    }

    public ConfigReader reader() {
        return loader.reader();
    }

    public Messenger messenger() {
        return messenger;
    }

    public Logger logger() {
        return logger;
    }

    public Actions actions() {
        return actions;
    }

    public Prompts prompts() {
        return prompts;
    }

    public ConditionEvaluator conditions() {
        return conditions;
    }

    public ScreenMemory memory() {
        return memory;
    }

    public Items items() {
        return items;
    }

    public InventoryView inventories() {
        return inventories;
    }

    public DialogView dialogs() {
        return dialogs;
    }

    // every canvas goes into the one pack, those of the prompts too
    private void writeCanvasPack() {
        canvasPack.write(loader.shared().pack(), loader.all().values(), prompts.dialogs());
    }

    private ScreenView view(GuiSession session) {
        return session.renderer() == GuiSettings.Renderer.DIALOG ? dialogs : inventories;
    }

    public static final class Builder {

        private final JavaPlugin plugin;
        private final Messenger messenger;
        private final AnimationManager animations;
        private final Targets targets;

        private MaterialResolver.HookResolver hooks = MaterialResolver.HookResolver.NONE;
        private MaterialResolver.HeadResolver heads = MaterialResolver.HeadResolver.NONE;
        private Function<String, UUID> players = name -> null;
        private Predicate<Player> dialogSupport;
        private DoubleFunction<String> cooldownFormatter =
                seconds -> String.valueOf(Math.max(1L, (long) Math.ceil(seconds)));
        private Set<String> layoutReplaceKeys = Set.of();
        private Consumer<Actions> actionSetup = actions -> {
        };

        private Builder(JavaPlugin plugin, Messenger messenger, AnimationManager animations, Targets targets) {
            this.plugin = plugin;
            this.messenger = messenger;
            this.animations = animations;
            this.targets = targets;
            this.dialogSupport = new DialogClientSupport(plugin.getLogger());
        }

        public Builder hooks(MaterialResolver.HookResolver hooks) {
            this.hooks = hooks;
            return this;
        }

        public Builder heads(MaterialResolver.HeadResolver heads) {
            this.heads = heads;
            return this;
        }

        public Builder players(Function<String, UUID> players) {
            this.players = players;
            return this;
        }

        public Builder dialogSupport(Predicate<Player> dialogSupport) {
            this.dialogSupport = dialogSupport;
            return this;
        }

        public Builder cooldownFormatter(DoubleFunction<String> cooldownFormatter) {
            this.cooldownFormatter = cooldownFormatter;
            return this;
        }

        public Builder layoutReplaceKeys(Set<String> layoutReplaceKeys) {
            this.layoutReplaceKeys = Set.copyOf(layoutReplaceKeys);
            return this;
        }

        // registers a plugin's own actions before GUIs load, so that the loader knows their traits
        public Builder actions(Consumer<Actions> setup) {
            this.actionSetup = actionSetup.andThen(setup);
            return this;
        }

        public @Nullable GuiManager build() {
            Logger logger = plugin.getLogger();
            ConditionEvaluator conditions = new ConditionEvaluator(logger::warning);
            Actions actions = new Actions(conditions, logger);

            BuiltinActions.install(actions, targets);
            actionSetup.accept(actions);

            GuiLoader loader = new GuiLoader(
                    plugin, layoutReplaceKeys, PlayerInventoryMask.supported(), actions::has);

            if (!loader.load()) {
                return null;
            }

            Prompts prompts = new Prompts(plugin, messenger);

            return prompts.load(loader.shared())
                    ? new GuiManager(this, loader, prompts, conditions, actions)
                    : null;
        }
    }
}