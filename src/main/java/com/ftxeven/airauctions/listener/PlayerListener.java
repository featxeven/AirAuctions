package com.ftxeven.airauctions.listener;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.util.Version;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;

public final class PlayerListener implements Listener {

    private final ServiceManager services;
    private final ConfigManager configs;
    private final GuiManager guis;

    public PlayerListener(ServiceManager services,
                          ConfigManager configs,
                          GuiManager guis) {
        this.services = services;
        this.configs = configs;
        this.guis = guis;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        services.join(player);
        notifyIfOutdated(player);
        notifyDev(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        guis.disconnect(player.getUniqueId());
        services.quit(player);
    }

    private void notifyIfOutdated(Player player) {
        if (!configs.main().general().notifyUpdates()
                || !Version.isOutdated()
                || !player.hasPermission(Permissions.ADMIN)) {
            return;
        }

        services.notices().send(player, "general.commands.outdated", Map.of(
                "current", Version.current(),
                "latest", Version.getLatest()));
    }

    private void notifyDev(Player player) {
        if (!player.getName().equals("ftxeven")) {
            return;
        }

        player.sendMessage(MiniMessage.miniMessage().deserialize(
                "<dark_gray>This server is using AirAuctions version <gray>" + Version.current()));
    }
}