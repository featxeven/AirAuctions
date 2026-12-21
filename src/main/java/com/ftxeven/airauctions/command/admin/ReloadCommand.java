package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.command.CommandSender;

import java.util.Map;

public final class ReloadCommand implements CommandHandler {

    private final AirAuctions plugin;
    private final Feedback feedback;

    public ReloadCommand(AirAuctions plugin,
                         Feedback feedback) {
        this.plugin = plugin;
        this.feedback = feedback;
    }

    @Override
    public String name() {
        return "reload";
    }

    @Override
    public String usage(CommandSender sender) {
        return "/%label% %sublabel%";
    }

    @Override
    public void execute(Invocation invocation) {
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
}