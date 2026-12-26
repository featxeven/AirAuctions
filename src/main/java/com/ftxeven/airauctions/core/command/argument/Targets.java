package com.ftxeven.airauctions.core.command.argument;

import com.ftxeven.airauctions.core.command.CommandDispatcher;
import com.ftxeven.airauctions.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

// who a typed player argument or selector stands for, checking permissions where a command acts on them
public final class Targets {

    private final Lookup players;
    private final Supplier<Map<Selector, String>> selectors;
    private final CommandDispatcher.Messages messages;

    public Targets(Lookup players,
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

    public boolean matches(Selector selector,
                           String typed) {
        return typed.equalsIgnoreCase(selectors.get().get(selector));
    }

    // Resolving

    // who a token reaches among those online, without permissions: everyone for the 'all' selector, else the
    // player named
    public List<Player> online(String typed) {
        return matches(Selector.ALL, typed) ? everyone() : players.online(typed).stream().toList();
    }

    // anyone, online or not. A null 'typed' means the sender. 'action' runs later for an offline player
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
                action.accept(new Target.Online(everyone()));
            }
        } else if (access.server() != null && matches(Selector.SERVER, typed)) {
            if (permitted(sender, access.server())) {
                action.accept(new Target.Server());
            }
        } else if (access.others() == null || permitted(sender, access.others())) {
            // any typed name needs the "others" node, the sender's own included
            if (sender instanceof Player player && players.isSelf(player, typed)) {
                action.accept(self(player));
            } else {
                find(sender, typed, found -> action.accept(
                        new Target.Single(found.uuid(), found.name(), isSender(sender, found.uuid()))
                ));
            }
        }
    }

    // online players only, so there is no server selector
    public void resolveLive(CommandSender sender,
                            @Nullable String typed,
                            Access access,
                            Consumer<LiveTarget> action) {
        if (typed == null) {
            if (sender instanceof Player player) {
                action.accept(new LiveTarget.Single(player, true));
            } else {
                messages.playerOnly(sender);
            }
        } else if (access.all() != null && matches(Selector.ALL, typed)) {
            if (permitted(sender, access.all())) {
                action.accept(new LiveTarget.Online(everyone()));
            }
        } else if (access.others() == null || permitted(sender, access.others())) {
            if (sender instanceof Player player && players.isSelf(player, typed)) {
                action.accept(new LiveTarget.Single(player, true));
            } else {
                players.online(typed).ifPresentOrElse(
                        found -> action.accept(new LiveTarget.Single(found, found.equals(sender))),
                        () -> messages.playerNotOnline(sender, typed)
                );
            }
        }
    }

    // one named player, without permissions or selectors. Online players answer at once, the rest after an
    // off-thread lookup
    public void find(CommandSender sender,
                     String typed,
                     Consumer<Known> action) {
        players.online(typed).ifPresentOrElse(
                player -> action.accept(new Known(player.getUniqueId(), player.getName())),
                () -> Scheduler.runAsync(() -> {
                    Optional<Known> found = players.find(typed);

                    Scheduler.runTargetAware(sender, () -> found.ifPresentOrElse(
                            action,
                            () -> messages.unknownPlayer(sender, typed)
                    ));
                })
        );
    }

    // Running

    // on the player's own thread when they are online, inline otherwise
    public void runOnOwner(Target.Single target,
                           Consumer<Optional<Player>> action) {
        Player online = Bukkit.getPlayer(target.uuid());

        if (online != null) {
            Scheduler.runEntity(online, () -> action.accept(Optional.of(online)));
        } else {
            action.accept(Optional.empty());
        }
    }

    // every stored player: online ones on their own thread, offline ones on the async thread walking the list
    public void forEachServerMember(BiConsumer<UUID, Optional<Player>> action,
                                    Runnable onComplete) {
        Scheduler.runAsync(() -> {
            for (UUID uuid : players.all()) {
                Player online = Bukkit.getPlayer(uuid);

                if (online != null) {
                    Scheduler.runEntity(online, () -> action.accept(uuid, Optional.of(online)));
                } else {
                    action.accept(uuid, Optional.empty());
                }
            }

            Scheduler.runGlobal(onComplete);
        });
    }

    // 'onSingle' for one player. For many, 'onLive' or 'onOffline' for each, then 'onBulkDone' once
    public void run(Target target,
                    Consumer<Target.Single> onSingle,
                    Consumer<Player> onLive,
                    Consumer<UUID> onOffline,
                    Runnable onBulkDone) {
        switch (target) {
            case Target.Single single -> onSingle.accept(single);
            case Target.Online many -> {
                many.players().forEach(player -> Scheduler.runEntity(player, () -> onLive.accept(player)));
                onBulkDone.run();
            }
            case Target.Server ignored -> forEachServerMember(
                    (uuid, online) -> online.ifPresentOrElse(onLive, () -> onOffline.accept(uuid)),
                    onBulkDone
            );
        }
    }

    // Internals

    private boolean permitted(CommandSender sender,
                              String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }

        messages.noPermission(sender, permission);
        return false;
    }

    private static List<Player> everyone() {
        return List.copyOf(Bukkit.getOnlinePlayers());
    }

    private static boolean isSender(CommandSender sender,
                                    UUID uuid) {
        return sender instanceof Player player && player.getUniqueId().equals(uuid);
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

    public sealed interface LiveTarget {

        record Single(Player player,
                      boolean self) implements LiveTarget {}

        record Online(List<Player> players) implements LiveTarget {}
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

    // where a project's players come from. Only 'find' has to be written, so a lambda is enough
    @FunctionalInterface
    public interface Lookup {

        // anyone who has joined. Called off-thread, so it may read storage
        Optional<Known> find(String typed);

        // called on the sender's thread, so it must not read storage
        default Optional<Player> online(String typed) {
            return Optional.ofNullable(Bukkit.getPlayerExact(typed));
        }

        default boolean isSelf(Player player,
                               String typed) {
            return player.getName().equalsIgnoreCase(typed);
        }

        // who the server selector covers
        default Iterable<UUID> all() {
            return Arrays.stream(Bukkit.getOfflinePlayers())
                    .map(OfflinePlayer::getUniqueId)
                    .toList();
        }
    }
}