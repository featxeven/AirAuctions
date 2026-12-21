package com.ftxeven.airauctions.command;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.admin.*;
import com.ftxeven.airauctions.command.player.*;
import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.command.CommandDispatcher;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.core.command.CommandRegistrar;
import com.ftxeven.airauctions.core.command.argument.DurationUnits;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;
import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.util.Scheduler;

import java.util.List;

// the one place the command tree is put together
public final class CommandManager {

    private final AirAuctions plugin;
    private final CommandRegistrar registrar;
    private final List<CommandHandler> roots;

    public CommandManager(AirAuctions plugin) {
        this.plugin = plugin;

        ConfigManager configs = plugin.configs();
        ServiceManager services = plugin.services();
        Feedback feedback = new Feedback(configs, plugin.messenger());
        DurationUnits durations = new DurationUnits(() -> configs.commands().durationUnits());
        Targets targets = new Targets(
                name -> services.players()
                        .findByName(name)
                        .map(data -> new Targets.Known(data.uuid(), data.name())),
                () -> configs.commands().selectors(),
                feedback
        );

        BaseCommand.Context ctx = new BaseCommand.Context(
                configs,
                plugin.messenger(),
                services,
                plugin.guis(),
                feedback,
                targets,
                completer(services, durations, targets),
                durations
        );

        CommandDispatcher dispatcher = new CommandDispatcher(
                feedback,
                () -> configs.main().general().strictArgs()
        );

        this.registrar = new CommandRegistrar(plugin, dispatcher);
        this.roots = List.of(adminTree(feedback), auctionhouseTree(ctx));
    }

    // Command tree

    private CommandHandler adminTree(Feedback feedback) {
        return new AdminCommand(feedback, List.of(
                new ReloadCommand(plugin, feedback),
                new VersionCommand(plugin, feedback),
                new SimulateCommand(plugin, feedback),
                new OpenCommand(plugin, feedback)
        ));
    }

    private static CommandHandler auctionhouseTree(BaseCommand.Context ctx) {
        return new AuctionhouseCommand(ctx, List.of(
                new SlotsCommand(ctx),
                new SellCommand(ctx),
                new BidCommand(ctx),
                new DeleteCommand(ctx),
                ViewCommand.own(ctx, "listings", GuiIds.PLAYER_ACTIVE, GuiIds.TARGET_ACTIVE),
                ViewCommand.own(ctx, "expired", GuiIds.PLAYER_EXPIRED, GuiIds.TARGET_EXPIRED),
                ViewCommand.own(ctx, "storage", GuiIds.PLAYER_STORAGE, GuiIds.TARGET_STORAGE),
                ViewCommand.own(ctx, "history", GuiIds.PLAYER_HISTORY, GuiIds.TARGET_HISTORY),
                new SearchCommand(ctx),
                ViewCommand.player(ctx, GuiIds.PLAYER_ACTIVE, GuiIds.TARGET_ACTIVE)
        ));
    }

    private TabCompleteEngine completer(ServiceManager services,
                                        DurationUnits durations,
                                        Targets targets) {
        TabSources sources = TabSources.builtins(durations, targets)
                .register("ECONOMY_OPTIONS", (context, param) -> services.economy().economyKeys())
                .register("LISTING_IDS", (context, param) -> TabSources.matching(
                        services.listings().findRecentIds(500),
                        context.partial(),
                        TabSources.limit(param, 50)
                ));

        return new TabCompleteEngine(sources, new ConditionEvaluator(plugin.getLogger()::warning));
    }

    // Registration

    public void registerAll() {
        roots.stream()
                .filter(CommandHandler::enabled)
                .forEach(registrar::register);
        registerShortcuts();
    }

    // applies renamed, added and removed commands and shortcuts
    public void reload() {
        Scheduler.runGlobal(() -> {
            registrar.unregisterAll();
            registerAll();
            registrar.refreshClients();
        });
    }

    private void registerShortcuts() {
        plugin.configs().commands().shortcuts().forEach((name, shortcut) -> roots.stream()
                .filter(root -> root.enabled() && root.matches(shortcut.command()))
                .findFirst()
                .ifPresentOrElse(
                        root -> registrar.register(name, shortcut.aliases(), root, shortcut.args()),
                        () -> plugin.getLogger().warning("Shortcut '" + name + "' points at '" + shortcut.command()
                                + "', which isn't a registered command, skipping it")
                ));
    }
}