package com.ftxeven.airauctions.service;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

// the one place a lang key turns into a message, refusals included
public final class Notices {

    private final ConfigManager configs;
    private final Messenger messenger;

    public Notices(ConfigManager configs,
                   Messenger messenger) {
        this.configs = configs;
        this.messenger = messenger;
    }

    // Messages: nothing happens without a target

    public void send(@Nullable CommandSender to,
                     String langKey) {
        send(to, langKey, Map.of());
    }

    public void send(@Nullable CommandSender to,
                     String langKey,
                     Map<String, String> placeholders) {
        messenger.send(to, message(langKey, placeholders));
    }

    // a player by id, who hears it only when online
    public void send(UUID to,
                     String langKey,
                     Map<String, String> placeholders) {
        send(Bukkit.getPlayer(to), langKey, placeholders);
    }

    public void broadcast(String langKey,
                          Map<String, String> placeholders,
                          Predicate<Player> audience) {
        messenger.broadcast(message(langKey, placeholders), audience);
    }

    // Refusals

    public void send(CommandSender to,
                     Denial denial) {
        send(to, denial, Map.of());
    }

    // 'base' holds what the message can use besides the denial's own values, which win
    public void send(CommandSender to,
                     Denial denial,
                     Map<String, String> base) {
        if (denial.equals(Denial.CANCELLED)) {
            return;
        }

        Map<String, String> placeholders = new HashMap<>(base);
        placeholders.putAll(denial.placeholders());

        send(to, denial.langKey(), placeholders);
    }

    // says why when 'outcome' is a refusal, and returns whether it was
    public boolean report(CommandSender to,
                          Outcome<?> outcome) {
        return report(to, outcome, Map.of());
    }

    public boolean report(CommandSender to,
                          Outcome<?> outcome,
                          Map<String, String> base) {
        if (outcome instanceof Outcome.Denied<?> denied) {
            send(to, denied.denial(), base);
            return true;
        }

        return false;
    }

    private Message message(String langKey,
                            Map<String, String> placeholders) {
        return Message.of(configs.lang().get(langKey), placeholders);
    }
}