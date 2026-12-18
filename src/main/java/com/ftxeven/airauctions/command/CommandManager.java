package com.ftxeven.airauctions.command;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.admin.AdminCommand;
import com.ftxeven.airauctions.command.player.AuctionhouseCommand;
import com.ftxeven.airauctions.core.command.AsyncTabCompleteListener;
import com.ftxeven.airauctions.core.command.CommandRegistry;
import com.ftxeven.airauctions.core.command.DurationUnits;
import com.ftxeven.airauctions.core.command.DynamicCommandRegistry;
import com.ftxeven.airauctions.core.command.Shortcuts;
import com.ftxeven.airauctions.core.command.Shortcuts.Shortcut;
import com.ftxeven.airauctions.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.airauctions.core.command.tabcomplete.TabSourceRegistry;
import com.ftxeven.airauctions.core.condition.ConditionEvaluator;

import java.util.Map;
import java.util.Optional;

public final class CommandManager {

    private final AirAuctions plugin;

    private final CommandDispatcher dispatcher;
    private final DynamicCommandRegistry dynamicCommands;
    private final CommandRegistry commands = new CommandRegistry();
    private final BaseCommand.Context ctx;
    private final DurationUnits durationUnits;

    public CommandManager(AirAuctions plugin) {
        this.plugin = plugin;

        this.dispatcher = new CommandDispatcher(plugin.messenger(), plugin.configs());
        this.dynamicCommands = new DynamicCommandRegistry(plugin);
        this.durationUnits = new DurationUnits(() -> plugin.configs().commands().durationUnits());

        Selectors selectors = new Selectors(() -> plugin.configs().commands().selectors());
        Feedback feedback = new Feedback(plugin.configs(), plugin.messenger());
        Scopes scopes = new Scopes(
                plugin.configs(),
                plugin.messenger(),
                plugin.services(),
                selectors,
                feedback
        );

        this.ctx = new BaseCommand.Context(
                plugin.configs(),
                plugin.messenger(),
                plugin.services(),
                buildTabCompleteEngine(selectors),
                feedback,
                scopes
        );
    }

    public void registerAll() {
        registerAdminCommand();
        registerPlayerCommands();
        registerShortcuts();
        registerAsyncTabComplete();
    }

    private void registerAdminCommand() {
        AdminCommand executor = new AdminCommand(plugin);
        plugin.registerCommand("airauctions", "Plugin management command.", executor);
    }

    private void registerPlayerCommands() {
        register(new AuctionhouseCommand(ctx, dispatcher, durationUnits, plugin.guis()));
    }

    private void register(CommandHandler command) {
        if (!command.enabled()) {
            return;
        }

        dynamicCommands.register(
                command.name(),
                command.aliases(),
                command.permission(),
                dispatcher.asExecutor(command)
        );

        commands.register(command);
    }

    private void registerShortcuts() {
        for (Map.Entry<String, Shortcut> entry : plugin.configs().commands().shortcuts().entrySet()) {
            String shortcutKey = entry.getKey();
            Shortcuts.Target target = Shortcuts.target(entry.getValue());

            Optional<CommandHandler> targetCommand = commands.match(target.command());
            if (targetCommand.isEmpty()) {
                plugin.getLogger().warning(
                        "Shortcut '" + shortcutKey + "' in " + plugin.configs().commands().fileName()
                                + " points at '" + target.command() + "', which isn't a registered command - skipping it"
                );
                continue;
            }

            dynamicCommands.register(
                    shortcutKey,
                    entry.getValue().aliases(),
                    targetCommand.get().permission(),
                    dispatcher.asExecutor(targetCommand.get()),
                    typedArgs -> Shortcuts.merge(target.args(), typedArgs)
            );
        }
    }

    private void registerAsyncTabComplete() {
        new AsyncTabCompleteListener(plugin, dynamicCommands).register();
    }

    private TabCompleteEngine buildTabCompleteEngine(Selectors selectors) {
        TabSourceRegistry sources = TabSources.build(plugin.services(), durationUnits, selectors);
        ConditionEvaluator conditions = new ConditionEvaluator(plugin.getLogger()::warning);

        return new TabCompleteEngine(sources, conditions);
    }
}