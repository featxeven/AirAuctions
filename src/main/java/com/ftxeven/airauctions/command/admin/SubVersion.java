package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.util.Version;
import org.bukkit.command.CommandSender;

import java.util.Map;

public final class SubVersion implements CommandHandler {

    private final AirAuctions plugin;

    public SubVersion(AirAuctions plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "version";
    }

    @Override
    public String permission() {
        return Permissions.ADMIN;
    }

    @Override
    public String usage() {
        return "/airauctions version";
    }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        String current = plugin.getPluginMeta().getVersion();

        plugin.messenger().send(
                sender,
                plugin.configs().lang().get("general.commands.version"),
                Map.of("version", current)
        );

        if (Version.isOutdated()) {
            plugin.messenger().send(
                    sender,
                    plugin.configs().lang().get("general.commands.outdated"),
                    Map.of(
                            "current", current,
                            "latest", Version.getLatest()
                    )
            );
        }
    }
}