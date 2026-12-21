package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.util.Version;
import org.bukkit.command.CommandSender;

import java.util.Map;

public final class VersionCommand implements CommandHandler {

    private final AirAuctions plugin;
    private final Feedback feedback;

    public VersionCommand(AirAuctions plugin,
                          Feedback feedback) {
        this.plugin = plugin;
        this.feedback = feedback;
    }

    @Override
    public String name() {
        return "version";
    }

    @Override
    public String usage(CommandSender sender) {
        return "/%label% %sublabel%";
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String current = plugin.getPluginMeta().getVersion();

        feedback.send(sender, "general.commands.version", Map.of("version", current));

        if (Version.isOutdated()) {
            feedback.send(
                    sender,
                    "general.commands.outdated",
                    Map.of("current", current, "latest", Version.getLatest())
            );
        }
    }
}