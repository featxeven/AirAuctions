package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.SubCommand;
import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.command.CommandDispatch;
import com.ftxeven.airauctions.core.command.DynamicCommand;
import com.ftxeven.airauctions.command.Selectors;
import com.ftxeven.airauctions.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.permission.PermissionTiers;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.Messenger;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

public final class SubSlots implements SubCommand {

    private static final String KEY = "slots";
    private static final String GIVE = "give";

    private static final String SCOPE_ONLINE = "online";
    private static final String SCOPE_ALL = "all";

    private final ConfigManager configs;
    private final Messenger messenger;
    private final ServiceManager services;
    private final TabCompleteEngine tabComplete;
    private final Selectors selectors;

    public SubSlots(ConfigManager configs, Messenger messenger, ServiceManager services,
                    TabCompleteEngine tabComplete, Selectors selectors) {
        this.configs = configs;
        this.messenger = messenger;
        this.services = services;
        this.tabComplete = tabComplete;
        this.selectors = selectors;
    }

    @Override
    public String name() {
        return config().name();
    }

    @Override
    public List<String> aliases() {
        return config().aliases();
    }

    @Override
    public boolean enabled() {
        return config().enabled();
    }

    @Override
    public String permission() {
        return Permissions.command(KEY);
    }

    @Override
    public int minArgs() {
        return 3;
    }

    @Override
    public int maxArgs() {
        return 3;
    }

    @Override
    public String usage() {
        return config().usage();
    }

    @Override
    public void execute(CommandSender sender, String label, String subLabel, String[] args) {
        DynamicCommand config = config();

        String action = resolveAction(config, args[0]);
        if (action == null) {
            sendIncorrectUsage(sender, config, label, subLabel);
            return;
        }

        String targetToken = args[1];

        if (selectors.isAll(targetToken)) {
            if (requirePermission(sender, Permissions.commandAll(KEY))) {
                withAmount(sender, args[2], amount -> applyToOnline(sender, action, amount));
            }
            return;
        }
        if (selectors.isServer(targetToken)) {
            if (requirePermission(sender, Permissions.commandServer(KEY))) {
                withAmount(sender, args[2], amount -> applyToServer(sender, action, amount));
            }
            return;
        }

        Optional<PlayerData> target = services.players().findByName(targetToken);
        if (target.isEmpty()) {
            messenger.send(sender, configs.lang().get("errors.access.player-never-joined"), Map.of("player", targetToken));
            return;
        }

        withAmount(sender, args[2], amount -> applySingle(sender, action, amount, target.get()));
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        return tabComplete.complete(sender, config(), args);
    }

    // Single target

    private void applySingle(CommandSender sender, String action, int amount, PlayerData target) {
        PlayerService.SlotAdjustment result = services.players().adjustExtraSlots(target.uuid(), delta(action, amount));
        int total = services.validator().maxActiveListings(target.uuid());

        Map<String, String> placeholders = placeholders(result, total);
        if (isSender(sender, target.uuid())) {
            messenger.send(sender, template(action, "self"), placeholders);
            return;
        }

        placeholders.put("target", target.name());
        messenger.send(sender, template(action, "other"), placeholders);
        notifyTarget(sender, action, target.uuid(), result);
    }

    private void applyToOnline(CommandSender sender, String action, int amount) {
        List<UUID> online = Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList();
        runBulk(sender, action, amount, SCOPE_ONLINE, () -> online);
    }

    private void applyToServer(CommandSender sender, String action, int amount) {
        runBulk(sender, action, amount, SCOPE_ALL, () -> services.players().allUuids());
    }

    private void runBulk(CommandSender sender, String action, int amount, String scope,
                         Supplier<Collection<UUID>> targets) {
        int delta = delta(action, amount);

        Scheduler.runAsync(() -> {
            int affected = 0;
            try {
                for (UUID uuid : targets.get()) {
                    PlayerService.SlotAdjustment result = services.players().adjustExtraSlots(uuid, delta);
                    if (result.applied() == 0) {
                        continue;
                    }
                    affected++;
                    // the sender already gets the summary line
                    if (!isSender(sender, uuid)) {
                        notifyTarget(sender, action, uuid, result);
                    }
                }
            } catch (RuntimeException e) {
                Scheduler.runGlobal(() -> messenger.send(sender, configs.lang().get("errors.database")));
                throw e; // still surfaces the stack trace in the console
            }

            int count = affected;
            Scheduler.runGlobal(() -> announceBulk(sender, action, scope, amount, count));
        });
    }

    private void announceBulk(CommandSender sender, String action, String scope, int amount, int affected) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("amount", String.valueOf(amount));
        placeholders.put("count", String.valueOf(affected));
        messenger.send(sender, template(action, scope), placeholders);
    }

    // Target feedback

    private void notifyTarget(CommandSender sender, String action, UUID uuid, PlayerService.SlotAdjustment result) {
        if (!CommandDispatch.targetFeedbackAllowed(sender, uuid, configs.main().general().consoleFeedback())) {
            return;
        }
        Player online = Bukkit.getPlayer(uuid);
        if (online == null) {
            return;
        }

        String admin = adminName(sender);
        Scheduler.runEntity(online, () -> {
            int total = services.validator().maxActiveListings(uuid);
            Map<String, String> placeholders = placeholders(result, total);
            placeholders.put("player", admin);
            messenger.send(online, template(action, "by"), placeholders);
        });
    }

    private Map<String, String> placeholders(PlayerService.SlotAdjustment result, int total) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("amount", String.valueOf(result.applied()));
        placeholders.put("extra", String.valueOf(result.total()));
        placeholders.put("total", PermissionTiers.display(total, configs.lang()));
        return placeholders;
    }

    private List<String> template(String action, String key) {
        return configs.lang().get("listings.slots." + action + "." + key);
    }

    // Helpers

    private void withAmount(CommandSender sender, String raw, IntConsumer onValid) {
        Integer amount = parseAmount(raw);
        if (amount == null) {
            messenger.send(sender, configs.lang().get("listings.slots.errors.invalid-amount"));
            return;
        }
        onValid.accept(amount);
    }

    private boolean requirePermission(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }
        messenger.send(sender, configs.lang().get("errors.access.no-permission"), Map.of("permission", permission));
        return false;
    }

    private boolean isSender(CommandSender sender, UUID uuid) {
        return sender instanceof Player player && player.getUniqueId().equals(uuid);
    }

    private int delta(String action, int amount) {
        return action.equals(GIVE) ? amount : -amount;
    }

    private String adminName(CommandSender sender) {
        return CommandDispatch.senderName(sender, configs.lang().get("general.console-name").getFirst());
    }

    private String resolveAction(DynamicCommand config, String typed) {
        for (Map.Entry<String, String> entry : config.actions().entrySet()) {
            if (entry.getValue().equalsIgnoreCase(typed)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private Integer parseAmount(String raw) {
        try {
            int amount = Integer.parseInt(raw);
            return amount > 0 ? amount : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void sendIncorrectUsage(CommandSender sender, DynamicCommand config, String label, String subLabel) {
        String usage = CommandDispatch.format(config.usage(), label, subLabel);
        messenger.send(sender, configs.lang().get("errors.access.incorrect-usage"), Map.of("usage", usage));
    }

    private DynamicCommand config() {
        return configs.commands().findSubcommandOrDisabled(KEY);
    }
}