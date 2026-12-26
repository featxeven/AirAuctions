package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.core.command.argument.Targets.Access;
import com.ftxeven.airauctions.core.command.argument.Targets.Target;
import com.ftxeven.airauctions.permission.PermissionTiers;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Supplier;

public final class SlotsCommand extends BaseCommand {

    private static final String KEY = "slots";
    private static final String GIVE = "give";
    private static final Access ACCESS = Access.bulk(
            Permissions.commandAll(KEY),
            Permissions.commandServer(KEY)
    );

    public SlotsCommand(Context ctx) {
        super(ctx, KEY);
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.exactly(3);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String[] args = invocation.args();
        Optional<String> action = spec().action(args[0]);

        if (action.isEmpty()) {
            sendUsage(invocation);
            return;
        }

        targets().resolve(sender, args[1], ACCESS, target -> {
            int amount = parseAmount(args[2]);

            if (amount <= 0) {
                feedback().send(sender, "listings.slots.errors.invalid-amount");
                return;
            }

            apply(sender, target, action.get(), amount);
        });
    }

    // Applying

    private void apply(CommandSender sender,
                       Target target,
                       String action,
                       int amount) {
        switch (target) {
            case Target.Single single -> applyToOne(sender, single, action, amount);
            case Target.Online online -> applyToMany(
                    sender,
                    action,
                    "online",
                    amount,
                    () -> online.players().stream().map(Player::getUniqueId).toList()
            );
            case Target.Server ignored -> applyToMany(
                    sender,
                    action,
                    "all",
                    amount,
                    () -> services().players().allUuids()
            );
        }
    }

    private void applyToOne(CommandSender sender,
                            Target.Single target,
                            String action,
                            int amount) {
        PlayerService.SlotAdjustment result =
                services().players().adjustExtraSlots(target.uuid(), delta(action, amount));
        Map<String, String> placeholders = placeholders(result, target.uuid());

        if (target.self()) {
            messenger().send(sender, Message.of(template(action, "self"), placeholders));
            return;
        }

        placeholders.put("target", target.name());
        messenger().send(sender, Message.of(template(action, "other"), placeholders));
        notifyAffected(sender, target.uuid(), action, result);
    }

    private void applyToMany(CommandSender sender,
                             String action,
                             String summary,
                             int amount,
                             Supplier<Collection<UUID>> targets) {
        int delta = delta(action, amount);

        Scheduler.runAsync(() -> {
            int affected = 0;

            try {
                for (UUID uuid : targets.get()) {
                    PlayerService.SlotAdjustment result = services().players().adjustExtraSlots(uuid, delta);

                    if (result.applied() != 0) {
                        affected++;
                        notifyAffected(sender, uuid, action, result);
                    }
                }
            } catch (RuntimeException e) {
                Scheduler.runTargetAware(sender, () -> feedback().send(sender, "errors.database"));
                throw e; // keeps the stack trace in the console
            }

            Map<String, String> placeholders =
                    Map.of("amount", String.valueOf(amount), "count", String.valueOf(affected));
            Scheduler.runTargetAware(sender,
                    () -> messenger().send(sender, Message.of(template(action, summary), placeholders)));
        });
    }

    // Messaging

    private void notifyAffected(CommandSender sender,
                                UUID uuid,
                                String action,
                                PlayerService.SlotAdjustment result) {
        feedback().notifyTarget(sender, uuid, template(action, "by"), recipient -> placeholders(result, uuid));
    }

    private Map<String, String> placeholders(PlayerService.SlotAdjustment result,
                                             UUID uuid) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("amount", String.valueOf(result.applied()));
        placeholders.put("extra", String.valueOf(result.total()));
        placeholders.put("total", PermissionTiers.display(
                services().validator().maxActiveListings(uuid),
                configs().lang()
        ));

        return placeholders;
    }

    private List<String> template(String action,
                                  String key) {
        return configs().lang().get("listings.slots." + action + "." + key);
    }

    // Parsing

    private static int delta(String action,
                             int amount) {
        return action.equals(GIVE) ? amount : -amount;
    }

    private static int parseAmount(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}