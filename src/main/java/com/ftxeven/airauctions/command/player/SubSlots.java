package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.command.Scopes.Scope;
import com.ftxeven.airauctions.command.Scopes.ScopeAccess;
import com.ftxeven.airauctions.permission.PermissionTiers;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.Scheduler;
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

public final class SubSlots extends BaseCommand {

    private static final String KEY = "slots";
    private static final String GIVE = "give";
    private static final ScopeAccess ACCESS = ScopeAccess.allAndServer(KEY);

    private static final String SCOPE_ONLINE = "online";
    private static final String SCOPE_ALL = "all";

    public SubSlots(Context ctx) {
        super(ctx, KEY);
    }

    @Override
    public int minArgs() { return 3; }

    @Override
    public int maxArgs() { return 3; }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        Optional<String> resolved = resolveAction(args[0]);
        if (resolved.isEmpty()) {
            sendUsageError(sender, label, subLabel);
            return;
        }

        String action = resolved.get();

        resolveScope(
                sender,
                args[1],
                ACCESS,
                scope -> withAmount(
                        sender,
                        args[2],
                        amount -> apply(sender, scope, action, amount)
                )
        );
    }

    private void apply(CommandSender sender,
                       Scope scope,
                       String action,
                       int amount) {
        switch (scope) {
            case Scope.Single single -> applySingle(sender, action, amount, single);
            case Scope.Online online -> applyToOnline(sender, action, amount, online);
            case Scope.Server ignored -> applyToServer(sender, action, amount);
        }
    }

    // Single target

    private void applySingle(CommandSender sender,
                             String action,
                             int amount,
                             Scope.Single target) {
        PlayerService.SlotAdjustment result = services().players().adjustExtraSlots(
                target.uuid(),
                delta(action, amount)
        );

        int total = services().validator().maxActiveListings(target.uuid());

        Map<String, String> placeholders = placeholders(result, total);
        if (target.self()) {
            messenger().send(sender, template(action, "self"), placeholders);
            return;
        }

        placeholders.put(
                "target",
                target.name()
        );

        messenger().send(sender, template(action, "other"), placeholders);

        notifyTarget(
                sender,
                target.uuid(),
                template(action, "by"),
                recipient -> targetPlaceholders(result, target.uuid())
        );
    }

    // Bulk

    private void applyToOnline(CommandSender sender,
                               String action,
                               int amount,
                               Scope.Online online) {
        List<UUID> uuids = online.players().stream()
                .map(Player::getUniqueId)
                .toList();

        runBulk(sender, action, amount, SCOPE_ONLINE, () -> uuids);
    }

    private void applyToServer(CommandSender sender,
                               String action,
                               int amount) {
        runBulk(
                sender,
                action,
                amount,
                SCOPE_ALL,
                () -> services().players().allUuids()
        );
    }

    private void runBulk(CommandSender sender,
                         String action,
                         int amount,
                         String scope,
                         Supplier<Collection<UUID>> targets) {
        int delta = delta(action, amount);

        Scheduler.runAsync(() -> {
            int affected = 0;

            try {
                for (UUID uuid : targets.get()) {
                    PlayerService.SlotAdjustment result = services().players().adjustExtraSlots(
                            uuid,
                            delta
                    );

                    if (result.applied() == 0) {
                        continue;
                    }

                    affected++;

                    // The sender already gets the summary line
                    if (!isSelf(sender, uuid)) {
                        notifyTarget(
                                sender,
                                uuid,
                                template(action, "by"),
                                recipient -> targetPlaceholders(result, uuid)
                        );
                    }
                }
            } catch (RuntimeException e) {
                Scheduler.runGlobal(() -> messenger().send(sender, configs().lang().get("errors.database")));
                throw e; // still surfaces the stack trace in the console
            }

            int count = affected;
            Scheduler.runGlobal(() -> announceBulk(sender, action, scope, amount, count));
        });
    }

    private void announceBulk(CommandSender sender,
                              String action,
                              String scope,
                              int amount,
                              int affected) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("amount", String.valueOf(amount));
        placeholders.put("count", String.valueOf(affected));

        messenger().send(sender, template(action, scope), placeholders);
    }

    // Placeholders

    // Evaluated on the target's own thread by Feedback.notifyTarget
    private Map<String, String> targetPlaceholders(PlayerService.SlotAdjustment result,
                                                   UUID uuid) {
        return placeholders(
                result,
                services().validator().maxActiveListings(uuid)
        );
    }

    private Map<String, String> placeholders(PlayerService.SlotAdjustment result,
                                             int total) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("amount", String.valueOf(result.applied()));
        placeholders.put("extra", String.valueOf(result.total()));
        placeholders.put("total", PermissionTiers.display(total, configs().lang()));

        return placeholders;
    }

    private List<String> template(String action,
                                  String key) {
        return configs().lang().get("listings.slots." + action + "." + key);
    }

    // Helpers

    private void withAmount(CommandSender sender,
                            String raw,
                            IntConsumer onValid) {
        Integer amount = parseAmount(raw);
        if (amount == null) {
            messenger().send(sender, configs().lang().get("listings.slots.errors.invalid-amount"));
            return;
        }

        onValid.accept(amount);
    }

    private int delta(String action, int amount) {
        return action.equals(GIVE) ? amount : -amount;
    }

    private Integer parseAmount(String raw) {
        try {
            int amount = Integer.parseInt(raw);
            return amount > 0 ? amount : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}