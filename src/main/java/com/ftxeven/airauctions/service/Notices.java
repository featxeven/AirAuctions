package com.ftxeven.airauctions.service;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import org.bukkit.command.CommandSender;

import java.util.HashMap;
import java.util.Map;

// the one place a refusal turns into a message, whether a command or a GUI ran into it
public final class Notices {

    private final ConfigManager configs;
    private final Messenger messenger;

    public Notices(ConfigManager configs,
                   Messenger messenger) {
        this.configs = configs;
        this.messenger = messenger;
    }

    public void send(CommandSender to,
                     Denial denial) {
        send(to, denial, Map.of());
    }

    // 'base' holds what the message can use besides the denial's own values, which win
    public void send(CommandSender to,
                     Denial denial,
                     Map<String, String> base) {
        Map<String, String> placeholders = new HashMap<>(base);
        placeholders.putAll(denial.placeholders());

        messenger.send(to, Message.of(configs.lang().get(denial.langKey()), placeholders));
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
}