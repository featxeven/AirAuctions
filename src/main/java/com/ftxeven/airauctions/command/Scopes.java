package com.ftxeven.airauctions.command;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.command.Selectors;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.util.Messenger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

public final class Scopes {

    public sealed interface Scope {

        record Single(UUID uuid,
                      String name,
                      boolean self) implements Scope {}

        record Online(List<Player> players) implements Scope {}

        record Server() implements Scope {}
    }

    public record ScopeAccess(@Nullable String others,
                              @Nullable String all,
                              @Nullable String server) {

        public static ScopeAccess othersOnly(String commandKey) {
            return new ScopeAccess(Permissions.commandOthers(commandKey), null, null);
        }

        public static ScopeAccess allAndServer(String commandKey) {
            return new ScopeAccess(
                    null,
                    Permissions.commandAll(commandKey),
                    Permissions.commandServer(commandKey)
            );
        }

        public static ScopeAccess namedOnly() {
            return new ScopeAccess(null, null, null);
        }

        public boolean canTargetOthers(CommandSender sender) {
            return others == null
                    || sender.hasPermission(others)
                    || (all != null && sender.hasPermission(all))
                    || (server != null && sender.hasPermission(server));
        }
    }

    private final ConfigManager configs;
    private final Messenger messenger;
    private final ServiceManager services;
    private final Selectors selectors;
    private final Feedback feedback;

    public Scopes(ConfigManager configs,
                  Messenger messenger,
                  ServiceManager services,
                  Selectors selectors,
                  Feedback feedback) {
        this.configs = configs;
        this.messenger = messenger;
        this.services = services;
        this.selectors = selectors;
        this.feedback = feedback;
    }

    // Target lookup

    public void resolveTarget(CommandSender sender,
                              String typed,
                              Consumer<PlayerData> onFound) {
        Optional<PlayerData> target = services.players().findByName(typed);
        if (target.isEmpty()) {
            messenger.send(
                    sender,
                    configs.lang().get("errors.access.player-never-joined"),
                    Map.of("player", typed)
            );
            return;
        }

        onFound.accept(target.get());
    }

    // Scope resolution

    public void resolve(CommandSender sender,
                        @Nullable String typed,
                        ScopeAccess access,
                        Consumer<Scope> onResolved) {
        if (typed == null) {
            feedback.requirePlayer(sender).ifPresent(player -> onResolved.accept(self(player)));
            return;
        }

        if (access.all() != null && selectors.isAll(typed)) {
            if (feedback.requirePermission(sender, access.all())) {
                onResolved.accept(new Scope.Online(List.copyOf(Bukkit.getOnlinePlayers())));
            }
            return;
        }

        if (access.server() != null && selectors.isServer(typed)) {
            if (feedback.requirePermission(sender, access.server())) {
                onResolved.accept(new Scope.Server());
            }
            return;
        }

        // Naming yourself never needs the "others" node
        if (sender instanceof Player player && player.getName().equalsIgnoreCase(typed)) {
            onResolved.accept(self(player));
            return;
        }

        if (access.others() != null && !feedback.requirePermission(sender, access.others())) {
            return;
        }

        resolveTarget(
                sender,
                typed,
                target -> onResolved.accept(new Scope.Single(target.uuid(), target.name(), false))
        );
    }

    private Scope.Single self(Player player) {
        return new Scope.Single(player.getUniqueId(), player.getName(), true);
    }
}