package com.ftxeven.airauctions.core.command;

import com.ftxeven.airauctions.core.command.CommandHandler.Arity;
import com.ftxeven.airauctions.core.command.CommandHandler.Invocation;
import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

// runs and tab-completes a command tree, checking each level on the way down
public final class CommandDispatcher {

    private final Messages messages;
    private final BooleanSupplier strictArgs;
    private final Gate gate;

    public CommandDispatcher(Messages messages,
                             BooleanSupplier strictArgs) {
        this(messages, strictArgs, (handler, invocation) -> true);
    }

    public CommandDispatcher(Messages messages,
                             BooleanSupplier strictArgs,
                             Gate gate) {
        this.messages = messages;
        this.strictArgs = strictArgs;
        this.gate = gate;
    }

    // Running

    public void dispatch(CommandHandler handler,
                         Invocation invocation) {
        CommandSender sender = invocation.sender();

        if (!handler.enabled()) {
            return;
        }

        if (!handler.allows(sender)) {
            if (!handler.explain(CommandHandler.Refusal.PERMISSION, invocation)) {
                messages.noPermission(sender, handler.permission());
            }
            return;
        }

        if (handler.playerOnly() && !(sender instanceof Player)) {
            if (!handler.explain(CommandHandler.Refusal.PLAYER_ONLY, invocation)) {
                messages.playerOnly(sender);
            }
            return;
        }

        handler.child(invocation.arg(0)).ifPresentOrElse(
                child -> dispatch(child, invocation.descend()),
                () -> execute(handler, invocation)
        );
    }

    private void execute(CommandHandler handler,
                         Invocation invocation) {
        CommandSender sender = invocation.sender();
        Arity arity = handler.arity(sender, invocation.args());
        int count = invocation.args().length;

        if (arity.tooFew(count)) {
            if (!handler.explain(CommandHandler.Refusal.USAGE, invocation)) {
                messages.incorrectUsage(sender, invocation.format(handler.usage(sender)));
            }
        } else if (arity.tooMany(count) && strictArgs.getAsBoolean()) {
            if (!handler.explain(CommandHandler.Refusal.TOO_MANY, invocation)) {
                messages.tooManyArguments(sender, invocation.format(handler.usage(sender)));
            }
        } else if (gate.allows(handler, invocation)) {
            handler.execute(invocation);
        }
    }

    // Tab-complete

    public List<String> complete(CommandHandler handler,
                                 CommandSender sender,
                                 String[] args) {
        if (!handler.visibleTo(sender)) {
            return List.of();
        }

        if (handler.children().isEmpty()) {
            return handler.tabComplete(sender, args);
        }

        if (args.length > 1) {
            return handler.child(args[0])
                    .map(child -> complete(child, sender, Arrays.copyOfRange(args, 1, args.length)))
                    .orElse(List.of());
        }

        List<String> names = handler.children().stream()
                .filter(child -> child.visibleTo(sender))
                .flatMap(child -> Stream.concat(Stream.of(child.name()), child.aliases().stream()))
                .toList();

        return TabSources.matching(names, args.length == 0 ? "" : args[0]);
    }

    // Types

    // a project's own last check before a handler runs, such as a cooldown. It tells the sender why when it refuses
    @FunctionalInterface
    public interface Gate {
        boolean allows(CommandHandler handler,
                       Invocation invocation);
    }

    // what the host project says when a check fails
    public interface Messages {

        void noPermission(CommandSender sender,
                          String permission);

        void playerOnly(CommandSender sender);

        void incorrectUsage(CommandSender sender,
                            String usage);

        void tooManyArguments(CommandSender sender,
                              String usage);

        void unknownPlayer(CommandSender sender,
                           String name);

        void playerNotOnline(CommandSender sender,
                             String name);
    }
}