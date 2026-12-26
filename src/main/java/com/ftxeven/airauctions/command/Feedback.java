package com.ftxeven.airauctions.command;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.command.CommandDispatcher;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

// every lang message commands send
public final class Feedback implements CommandDispatcher.Messages {

    private final ConfigManager configs;
    private final Messenger messenger;

    public Feedback(ConfigManager configs,
                    Messenger messenger) {
        this.configs = configs;
        this.messenger = messenger;
    }

    // Sending

    public void send(CommandSender sender,
                     String key) {
        send(sender, key, Map.of());
    }

    public void send(CommandSender sender,
                     String key,
                     Map<String, String> placeholders) {
        messenger.send(sender, Message.of(configs.lang().get(key), placeholders));
    }

    // Errors

    @Override
    public void noPermission(CommandSender sender,
                             String permission) {
        send(sender, "errors.access.no-permission", Map.of("permission", permission));
    }

    @Override
    public void playerOnly(CommandSender sender) {
        send(sender, "errors.access.player-only");
    }

    @Override
    public void incorrectUsage(CommandSender sender,
                               String usage) {
        send(sender, "errors.access.incorrect-usage", Map.of("usage", usage));
    }

    @Override
    public void tooManyArguments(CommandSender sender,
                                 String usage) {
        send(sender, "errors.access.too-many-arguments", Map.of("usage", usage));
    }

    @Override
    public void unknownPlayer(CommandSender sender,
                              String name) {
        send(sender, "errors.access.player-never-joined", Map.of("player", name));
    }

    public void playerNotOnline(CommandSender sender,
                                String name) {
        send(sender, "errors.access.player-not-found", Map.of("player", name));
    }

    // Target feedback

    // tells an online player what someone else did to them
    public void notifyTarget(CommandSender sender,
                             UUID target,
                             List<String> template,
                             Function<Player, Map<String, String>> placeholders) {
        boolean self = sender instanceof Player player && player.getUniqueId().equals(target);

        if (self || !(sender instanceof Player) && !configs.main().general().consoleFeedback()) {
            return;
        }

        Player recipient = Bukkit.getPlayer(target);

        if (recipient == null) {
            return;
        }

        String senderName = sender instanceof Player player
                ? player.getName()
                : configs.lang().get("general.console-name").getFirst();

        Scheduler.runEntity(recipient, () -> {
            Map<String, String> filled = new LinkedHashMap<>(placeholders.apply(recipient));
            filled.put("player", senderName);
            messenger.send(recipient, Message.of(template, filled));
        });
    }
}