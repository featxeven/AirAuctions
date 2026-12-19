package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.command.CommandSender;

import java.util.Map;

public final class SubReload implements CommandHandler {

    private final AirAuctions plugin;

    public SubReload(AirAuctions plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "reload";
    }

    @Override
    public String permission() {
        return Permissions.ADMIN;
    }

    @Override
    public String usage() {
        return "/airauctions reload";
    }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        long start = System.currentTimeMillis();

        if (!plugin.configs().reload()) {
            plugin.messenger().send(sender, plugin.configs().lang().get("errors.reload-failed"));
            return;
        }

        plugin.economy().reload();
        plugin.hooks().reload();
        plugin.services().reload();

        if (!plugin.listingGuis().reload()) {
            plugin.messenger().send(sender, plugin.configs().lang().get("errors.reload-failed"));
            return;
        }

        plugin.services().resyncMetadataAsync(
                () -> Scheduler.runTargetAware(sender, () -> {
                    long elapsed = System.currentTimeMillis() - start;

                    plugin.messenger().send(
                            sender,
                            plugin.configs().lang().get("general.commands.reload"),
                            Map.of("time", String.valueOf(elapsed))
                    );
                })
        );
    }
}