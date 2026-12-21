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

    public CommandDispatcher(Messages messages,
                             BooleanSupplier strictArgs) {
        this.messages = messages;
        this.strictArgs = strictArgs;
    }

    // Running

    public void dispatch(CommandHandler handler,
                         Invocation invocation) {
        CommandSender sender = invocation.sender();

        if (!handler.enabled()) {
            return;
        }

        if (!handler.allows(sender)) {
            messages.noPermission(sender, handler.permission());
            return;
        }

        if (handler.playerOnly() && !(sender instanceof Player)) {
            messages.playerOnly(sender);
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
        Arity arity = handler.arity(sender);
        int count = invocation.args().length;

        if (arity.tooFew(count)) {
            messages.incorrectUsage(sender, invocation.format(handler.usage(sender)));
        } else if (arity.tooMany(count) && strictArgs.getAsBoolean()) {
            messages.tooManyArguments(sender, invocation.format(handler.usage(sender)));
        } else {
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
    }
}