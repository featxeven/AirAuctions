package com.ftxeven.airauctions.core.gui.dialog;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Logger;

// What a client can show of a dialog
public final class DialogClientSupport implements Predicate<Player> {

    private static final int FIRST_DIALOG_PROTOCOL = 775; // 26.1, the first that can move an item onto a canvas

    private final Logger logger;
    private final Set<String> failed = ConcurrentHashMap.newKeySet();

    public DialogClientSupport(Logger logger) {
        this.logger = logger;
    }

    // whether the client can show dialogs
    @Override
    public boolean test(Player viewer) {
        return !isBedrock(viewer.getUniqueId()) && protocol(viewer) >= FIRST_DIALOG_PROTOCOL;
    }

    private boolean isBedrock(UUID id) {
        return askBedrock("floodgate", "org.geysermc.floodgate.api.FloodgateApi", "getInstance", "isFloodgatePlayer", id)
                || askBedrock("Geyser-Spigot", "org.geysermc.geyser.api.GeyserApi", "api", "isBedrockPlayer", id);
    }

    private boolean askBedrock(String pluginName,
                               String apiType,
                               String accessor,
                               String check,
                               UUID id) {
        Plugin plugin = enabled(pluginName);

        if (plugin == null) {
            return false;
        }

        try {
            Class<?> type = Class.forName(apiType, true, plugin.getClass().getClassLoader());
            Object api = type.getMethod(accessor).invoke(null);

            return api != null && (boolean) type.getMethod(check, UUID.class).invoke(api, id);
        } catch (ReflectiveOperationException | RuntimeException e) {
            warnOnce(pluginName, e);
            return false;
        }
    }

    private int protocol(Player viewer) {
        Plugin plugin = enabled("ViaVersion");

        if (plugin == null) {
            int own = viewer.getProtocolVersion();
            return own < 0 ? Integer.MAX_VALUE : own;
        }

        try {
            ClassLoader loader = plugin.getClass().getClassLoader();
            Object api = Class.forName("com.viaversion.viaversion.api.Via", true, loader)
                    .getMethod("getAPI")
                    .invoke(null);
            int version = (int) Class.forName("com.viaversion.viaversion.api.ViaAPI", true, loader)
                    .getMethod("getPlayerVersion", UUID.class)
                    .invoke(api, viewer.getUniqueId());

            return version < 0 ? Integer.MAX_VALUE : version;
        } catch (ReflectiveOperationException | RuntimeException e) {
            warnOnce("ViaVersion", e);
            return Integer.MAX_VALUE;
        }
    }

    private @Nullable Plugin enabled(String name) {
        Plugin plugin = Bukkit.getPluginManager().getPlugin(name);

        return plugin != null && plugin.isEnabled() ? plugin : null;
    }

    private void warnOnce(String pluginName,
                          Exception cause) {
        if (failed.add(pluginName)) {
            logger.warning("Could not ask " + pluginName + " whether a client can show dialogs (" + cause
                    + "), assuming it can");
        }
    }
}