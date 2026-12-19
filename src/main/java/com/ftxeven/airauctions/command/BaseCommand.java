package com.ftxeven.airauctions.command;

import com.ftxeven.airauctions.command.Scopes.Scope;
import com.ftxeven.airauctions.command.Scopes.ScopeAccess;
import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.command.CommandDispatch;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.core.command.DynamicCommand;
import com.ftxeven.airauctions.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.util.Messenger;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

public abstract class BaseCommand implements CommandHandler {

    public record Context(ConfigManager configs,
                          Messenger messenger,
                          ServiceManager services,
                          TabCompleteEngine tabCompleteEngine,
                          Feedback feedback,
                          Scopes scopes
    ) {}

    protected final Context ctx;
    private final String key;

    protected BaseCommand(Context ctx, String key) {
        this.ctx = ctx;
        this.key = key;
    }

    // Config-driven

    @Override
    public String name() { return config().name(); }

    @Override
    public List<String> aliases() { return config().aliases(); }

    @Override
    public boolean enabled() { return config().enabled(); }

    @Override
    public String usage() { return config().usage(); }

    @Override
    public String permission() { return Permissions.command(key); }

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        return tabCompleteEngine().complete(sender, config(), args);
    }

    protected final DynamicCommand config() {
        return configs().commands().findCommandOrDisabled(key);
    }

    protected final Optional<String> resolveAction(String typed) {
        for (Map.Entry<String, String> entry : config().actions().entrySet()) {
            if (entry.getValue().equalsIgnoreCase(typed)) {
                return Optional.of(entry.getKey());
            }
        }

        return Optional.empty();
    }

    // Shared dependencies

    protected final ConfigManager configs() { return ctx.configs(); }

    protected final Messenger messenger() { return ctx.messenger(); }

    protected final ServiceManager services() { return ctx.services(); }

    protected final TabCompleteEngine tabCompleteEngine() { return ctx.tabCompleteEngine(); }

    protected final Feedback feedback() { return ctx.feedback(); }

    protected final Scopes scopes() { return ctx.scopes(); }

    // Guards

    protected final <T> Optional<T> requireFound(Optional<T> resolved,
                                                 CommandSender sender,
                                                 String typed) {
        return feedback().requireFound(resolved, sender, typed);
    }

    protected final boolean isSelf(CommandSender sender,
                                   UUID targetUuid) {
        return sender instanceof Player player && player.getUniqueId().equals(targetUuid);
    }

    // Target feedback

    protected final void notifyTarget(CommandSender sender,
                                      UUID targetUuid,
                                      List<String> template,
                                      Function<Player, Map<String, String>> placeholders) {
        feedback().notifyTarget(sender, targetUuid, template, placeholders);
    }

    protected final void sendUsageError(CommandSender sender,
                                        String label,
                                        String subLabel) {
        String usage = CommandDispatch.format(usage(sender), label, subLabel);

        messenger().send(
                sender,
                configs().lang().get("errors.access.incorrect-usage"),
                Map.of("usage", usage)
        );
    }

    // Targets and scopes

    protected final void resolveTarget(CommandSender sender,
                                       String typed,
                                       Consumer<PlayerData> onFound) {
        scopes().resolveTarget(sender, typed, onFound);
    }

    protected final void resolveScope(CommandSender sender,
                                      @Nullable String typed,
                                      ScopeAccess access,
                                      Consumer<Scope> onResolved) {
        scopes().resolve(sender, typed, access, onResolved);
    }
}