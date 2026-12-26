package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.util.Version;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Map;

public final class AdminCommand implements CommandHandler {

    private final AirAuctions plugin;
    private final Feedback feedback;
    private final List<CommandHandler> children;

    public AdminCommand(AirAuctions plugin,
                        Feedback feedback,
                        Targets targets) {
        this.plugin = plugin;
        this.feedback = feedback;
        this.children = List.of(
                Subcommand.of(feedback, "reload", this::reload),
                Subcommand.of(feedback, "version", this::version),
                new OpenCommand(plugin, feedback, targets),
                new SimulateCommand(plugin, feedback)
        );
    }

    @Override
    public String name() {
        return "airauctions";
    }

    @Override
    public String description() {
        return "Plugin management command.";
    }

    // covers every subcommand
    @Override
    public String permission() {
        return Permissions.ADMIN;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.ANY;
    }

    @Override
    public String usage(CommandSender sender) {
        return "/%label% <subcommand>";
    }

    @Override
    public List<CommandHandler> children() {
        return children;
    }

    // only reached when no subcommand matched
    @Override
    public void execute(Invocation invocation) {
        feedback.send(invocation.sender(), "general.commands.usage");
    }

    private void reload(Invocation invocation) {
        CommandSender sender = invocation.sender();
        long start = System.currentTimeMillis();

        if (!plugin.configs().reload()) {
            feedback.send(sender, "errors.reload-failed");
            return;
        }

        plugin.economy().reload();
        plugin.hooks().reload();
        plugin.services().reload();

        if (!plugin.listingGuis().reload()) {
            feedback.send(sender, "errors.reload-failed");
            return;
        }

        plugin.commands().reload();
        plugin.services().resyncMetadataAsync(() -> Scheduler.runTargetAware(sender, () -> feedback.send(
                sender,
                "general.commands.reload",
                Map.of("time", String.valueOf(System.currentTimeMillis() - start))
        )));
    }

    private void version(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String current = plugin.getPluginMeta().getVersion();

        feedback.send(sender, "general.commands.version", Map.of("version", current));

        if (Version.isOutdated()) {
            feedback.send(sender, "general.commands.outdated",
                    Map.of("current", current, "latest", Version.getLatest()));
        }
    }
}