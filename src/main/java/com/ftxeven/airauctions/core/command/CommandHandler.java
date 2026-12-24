package com.ftxeven.airauctions.core.command;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

// one command or subcommand: who may run it, what it takes and what it does
public interface CommandHandler {

    // true when the command told the sender itself why the dispatcher stopped it
    default boolean explain(Refusal reason,
                            Invocation invocation) {
        return false;
    }

    // what the player types
    String name();

    // which command this is
    default String id() {
        return name();
    }

    default List<String> aliases() {
        return List.of();
    }

    default String description() {
        return "";
    }

    default boolean enabled() {
        return true;
    }

    default @Nullable String permission() {
        return null;
    }

    default boolean playerOnly() {
        return false;
    }

    default Arity arity(CommandSender sender) {
        return Arity.NONE;
    }

    // override this one when the count depends on what was typed, such as on the action
    default Arity arity(CommandSender sender,
                        String[] args) {
        return arity(sender);
    }

    // subcommands: the dispatcher routes to them and suggests their names
    default List<CommandHandler> children() {
        return List.of();
    }

    // may hold %label% and %sublabel%
    String usage(CommandSender sender);

    void execute(Invocation invocation);

    // suggestions of a command without children
    default List<String> tabComplete(CommandSender sender,
                                     String[] args) {
        return List.of();
    }

    // Checks

    default boolean allows(CommandSender sender) {
        String permission = permission();
        return permission == null || sender.hasPermission(permission);
    }

    default boolean visibleTo(CommandSender sender) {
        return enabled() && allows(sender);
    }

    default boolean matches(String label) {
        return name().equalsIgnoreCase(label) || aliases().stream().anyMatch(label::equalsIgnoreCase);
    }

    default Optional<CommandHandler> child(@Nullable String label) {
        if (label == null) {
            return Optional.empty();
        }

        return children().stream()
                .filter(child -> child.enabled() && child.matches(label))
                .findFirst();
    }

    // Types

    // why the dispatcher stopped a run
    enum Refusal {
        PERMISSION,
        PLAYER_ONLY,
        USAGE,
        TOO_MANY
    }

    // how many arguments a command takes. A 'max' of -1 means no limit
    record Arity(int min,
                 int max
    ) {
        public static final Arity NONE = new Arity(0, 0);
        public static final Arity ANY = new Arity(0, -1);

        public static Arity exactly(int count) {
            return new Arity(count, count);
        }

        public static Arity between(int min,
                                    int max) {
            return new Arity(min, max);
        }

        public static Arity atLeast(int min) {
            return new Arity(min, -1);
        }

        public boolean tooFew(int count) {
            return count < min;
        }

        public boolean tooMany(int count) {
            return max >= 0 && count > max;
        }
    }

    // one run of a command, as the handler it reached sees it. 'subLabel' is what the sender typed after the label to
    // get here, 'fixed' how many of the first 'args' come from a shortcut rather than from the sender
    record Invocation(CommandSender sender,
                      String label,
                      @Nullable String subLabel,
                      String[] args,
                      int fixed
    ) {
        // the same run one level down: args[0] named the subcommand
        public Invocation descend() {
            String typed = fixed > 0 ? subLabel : subLabel == null ? args[0] : subLabel + " " + args[0];

            return new Invocation(
                    sender,
                    label,
                    typed,
                    Arrays.copyOfRange(args, 1, args.length),
                    Math.max(0, fixed - 1)
            );
        }

        public @Nullable String arg(int index) {
            return index >= 0 && index < args.length ? args[index] : null;
        }

        // only for handlers that are playerOnly()
        public Player player() {
            return (Player) sender;
        }

        public String format(String usage) {
            String filled = usage.replace("%label%", label);

            return subLabel != null
                    ? filled.replace("%sublabel%", subLabel)
                    : filled.replace(" %sublabel%", "");
        }
    }
}