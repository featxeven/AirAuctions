package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.CommandDispatcher;
import com.ftxeven.airauctions.core.command.CommandRegistry;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;

import java.util.List;

public final class AdminCommand implements BasicCommand {

    private final CommandRegistry registry;
    private final CommandDispatcher dispatcher;
    private final AirAuctions plugin;

    public AdminCommand(AirAuctions plugin) {
        this.plugin = plugin;

        this.registry = new CommandRegistry()
                .register(new SubReload(plugin))
                .register(new SubVersion(plugin))
                .register(new SubSimulate(plugin))
                .register(new SubOpen(plugin));

        this.dispatcher = new CommandDispatcher(plugin.messenger(), plugin.configs());
    }

    @Override
    public void execute(CommandSourceStack commandSourceStack,
                        String[] args) {
        dispatcher.dispatch(
                registry,
                commandSourceStack.getSender(),
                "airauctions",
                args,
                () -> sendUsage(commandSourceStack.getSender())
        );
    }

    @Override
    public List<String> suggest(CommandSourceStack commandSourceStack,
                                String[] args) {
        return dispatcher.tabComplete(
                registry,
                commandSourceStack.getSender(),
                args
        );
    }

    @Override
    public String permission() {
        return "airauctions.admin";
    }

    private void sendUsage(CommandSender sender) {
        plugin.messenger().send(sender, plugin.configs().lang().get("general.commands.usage"));
    }
}