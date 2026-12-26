package com.ftxeven.airauctions.listener;

import com.ftxeven.airauctions.core.gui.GuiManager;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.event.packet.UncheckedSignChangeEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;

public final class GuiListener implements Listener {

    private final GuiManager guis;

    public GuiListener(GuiManager guis) {
        this.guis = guis;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            guis.handleInventoryClick(event, player);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            guis.handleInventoryDrag(event, player);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            guis.handleInventoryClose(player, event.getInventory());
        }
    }

    // A dialog button the server has to hear about arrives here
    @EventHandler
    public void onDialogClick(PlayerCustomClickEvent event) {
        if (event.getCommonConnection() instanceof PlayerGameConnection connection) {
            guis.handleDialogClick(connection.getPlayer(), event.getIdentifier(), event.getDialogResponseView());
        }
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        guis.prompts().handleChat(event);
    }

    @EventHandler
    public void onSign(UncheckedSignChangeEvent event) {
        guis.prompts().handleSign(event);
    }
}