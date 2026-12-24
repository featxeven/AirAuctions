package com.ftxeven.airauctions.core.action;

import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.util.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

// what a run of actions knows about where it happens
public interface ActionScope {

    CommandSender sender();

    Messenger messenger();

    Logger logger();

    // what conditions and commands read
    Map<String, String> placeholders();

    // the same, with typed values made safe to render
    Map<String, String> display();

    // answers the =flag prefixes of a line
    Function<String, String> flagResolver();

    // where this runs, for log messages
    String origin();

    // where this run's boss bars go
    default String slot() {
        return Message.DEFAULT_SLOT;
    }

    default Function<String, String> placeholderResolver() {
        return Placeholders.resolver(sender(), placeholders());
    }

    // fills in what Placeholders can't match on its own, before anything else reads 'text'
    default String expand(String text) {
        return text;
    }

    default String resolve(String text) {
        return Placeholders.apply(sender(), expand(text), placeholders());
    }

    // who 'to:<token>' reaches
    default List<Player> recipients(String token) {
        if (token.equals("*") || token.equalsIgnoreCase("all")) {
            return List.copyOf(Bukkit.getOnlinePlayers());
        }

        Player online = Bukkit.getPlayerExact(token);

        return online != null ? List.of(online) : List.of();
    }

    // ticks per unit of the times written for a title or bossbar
    default int ticksPerUnit() {
        return 1;
    }

    // something that had to be waited for is done
    default void onSettled() {
    }
}