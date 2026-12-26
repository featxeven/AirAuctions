package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

// a subcommand of /airauctions: a name, what it takes and what it does
abstract class Subcommand implements CommandHandler {

    protected final Feedback feedback;
    private final String name;
    private final String arguments;
    private final Arity arity;

    Subcommand(Feedback feedback,
               String name,
               String arguments,
               Arity arity) {
        this.feedback = feedback;
        this.name = name;
        this.arguments = arguments;
        this.arity = arity;
    }

    // one without arguments, which needs no class of its own
    static Subcommand of(Feedback feedback,
                         String name,
                         Consumer<Invocation> action) {
        return new Subcommand(feedback, name, "", Arity.NONE) {
            @Override
            public void execute(Invocation invocation) {
                action.accept(invocation);
            }
        };
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return arity;
    }

    @Override
    public String usage(CommandSender sender) {
        return ("/%label% %sublabel% " + arguments).strip();
    }

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        return args.length == 0
                ? List.of()
                : TabSources.matching(suggestions(sender, args), args[args.length - 1]);
    }

    // everything that fits the argument being typed, unfiltered
    protected Collection<String> suggestions(CommandSender sender,
                                             String[] args) {
        return List.of();
    }

    protected final void sendUsage(Invocation invocation) {
        CommandSender sender = invocation.sender();
        feedback.incorrectUsage(sender, invocation.format(usage(sender)));
    }

    protected static List<String> onlineNames() {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
    }
}