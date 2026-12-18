package com.ftxeven.airauctions.command;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.command.CommandDispatch;
import com.ftxeven.airauctions.util.Messenger;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

public final class Feedback {

    private final ConfigManager configs;
    private final Messenger messenger;

    public Feedback(ConfigManager configs,
                    Messenger messenger) {
        this.configs = configs;
        this.messenger = messenger;
    }

    // Guards

    public boolean requirePermission(CommandSender sender,
                                     String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }

        messenger.send(
                sender,
                configs.lang().get("errors.access.no-permission"),
                Map.of("permission", permission)
        );

        return false;
    }

    public Optional<Player> requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return Optional.of(player);
        }

        messenger.send(sender, configs.lang().get("errors.access.player-only"));
        return Optional.empty();
    }

    public <T> Optional<T> requireFound(Optional<T> resolved,
                                        CommandSender sender,
                                        String typed) {
        if (resolved.isEmpty()) {
            messenger.send(
                    sender,
                    configs.lang().get("errors.access.player-not-found"),
                    Map.of("player", typed)
            );
        }

        return resolved;
    }

    // Target feedback

    public void notifyTarget(CommandSender sender,
                             UUID targetUuid,
                             List<String> template,
                             Function<Player, Map<String, String>> placeholders) {
        if (!CommandDispatch.targetFeedbackAllowed(
                sender,
                targetUuid,
                configs.main().general().consoleFeedback()
        )) {
            return;
        }

        Player recipient = Bukkit.getPlayer(targetUuid);
        if (recipient == null) {
            return;
        }

        String senderName = CommandDispatch.senderName(
                sender,
                configs.lang().get("general.console-name").getFirst()
        );

        Scheduler.runEntity(recipient, () -> {
            Map<String, String> withPlayer = new LinkedHashMap<>(placeholders.apply(recipient));
            withPlayer.put("player", senderName);

            messenger.send(recipient, template, withPlayer);
        });
    }
}