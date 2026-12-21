package com.ftxeven.airauctions.core.command.argument;

import com.ftxeven.airauctions.core.command.CommandDispatcher;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

// turns a typed player argument or selector into who a command acts on, checking permissions on the way
public final class Targets {

    private final Function<String, Optional<Known>> players;
    private final Supplier<Map<Selector, String>> selectors;
    private final CommandDispatcher.Messages messages;

    public Targets(Function<String, Optional<Known>> players,
                   Supplier<Map<Selector, String>> selectors,
                   CommandDispatcher.Messages messages) {
        this.players = players;
        this.selectors = selectors;
        this.messages = messages;
    }

    // Selectors

    // the token configured for the selector of this key
    public Optional<String> token(@Nullable String key) {
        return Arrays.stream(Selector.values())
                .filter(selector -> selector.key().equalsIgnoreCase(key))
                .findFirst()
                .map(selector -> selectors.get().get(selector));
    }

    private boolean matches(Selector selector,
                            String typed) {
        return typed.equalsIgnoreCase(selectors.get().get(selector));
    }

    // Resolving

    // a null 'typed' means the sender
    public void resolve(CommandSender sender,
                        @Nullable String typed,
                        Access access,
                        Consumer<Target> action) {
        if (typed == null) {
            if (sender instanceof Player player) {
                action.accept(self(player));
            } else {
                messages.playerOnly(sender);
            }
        } else if (access.all() != null && matches(Selector.ALL, typed)) {
            if (permitted(sender, access.all())) {
                action.accept(new Target.Online(List.copyOf(Bukkit.getOnlinePlayers())));
            }
        } else if (access.server() != null && matches(Selector.SERVER, typed)) {
            if (permitted(sender, access.server())) {
                action.accept(new Target.Server());
            }
        } else if (sender instanceof Player player && player.getName().equalsIgnoreCase(typed)) {
            action.accept(self(player)); // naming yourself never needs the "others" node
        } else if (access.others() == null || permitted(sender, access.others())) {
            players.apply(typed).ifPresentOrElse(
                    found -> action.accept(new Target.Single(found.uuid(), found.name(), false)),
                    () -> messages.unknownPlayer(sender, typed)
            );
        }
    }

    private boolean permitted(CommandSender sender,
                              String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }

        messages.noPermission(sender, permission);
        return false;
    }

    private static Target.Single self(Player player) {
        return new Target.Single(player.getUniqueId(), player.getName(), true);
    }

    // Types

    public enum Selector {
        ALL("@a"),
        SERVER("@s");

        private final String fallback;

        Selector(String fallback) {
            this.fallback = fallback;
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        public String fallback() {
            return fallback;
        }
    }

    public sealed interface Target {

        record Single(UUID uuid,
                      String name,
                      boolean self) implements Target {}

        record Online(List<Player> players) implements Target {}

        record Server() implements Target {}
    }

    // Null 'others' lets anyone be named. Null 'all' or 'server' means the command has no such selector
    public record Access(@Nullable String others,
                         @Nullable String all,
                         @Nullable String server
    ) {
        public static final Access ANY_PLAYER = new Access(null, null, null);

        public static Access otherPlayers(String permission) {
            return new Access(permission, null, null);
        }

        public static Access bulk(String all,
                                  String server) {
            return new Access(null, all, server);
        }

        public boolean canTargetOthers(CommandSender sender) {
            return others == null
                    || sender.hasPermission(others)
                    || (all != null && sender.hasPermission(all))
                    || (server != null && sender.hasPermission(server));
        }
    }

    public record Known(UUID uuid,
                        String name) {}
}