package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.permission.Permissions;
import org.bukkit.command.CommandSender;

import java.util.List;

public final class AdminCommand implements CommandHandler {

    private final Feedback feedback;
    private final List<CommandHandler> children;

    public AdminCommand(Feedback feedback,
                        List<CommandHandler> children) {
        this.feedback = feedback;
        this.children = children;
    }

    @Override
    public String name() {
        return "airauctions";
    }

    @Override
    public String description() {
        return "Plugin management command.";
    }

    // covers every subcommand
    @Override
    public String permission() {
        return Permissions.ADMIN;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.ANY;
    }

    @Override
    public String usage(CommandSender sender) {
        return "/%label% <subcommand>";
    }

    @Override
    public List<CommandHandler> children() {
        return children;
    }

    // only reached when no subcommand matched
    @Override
    public void execute(Invocation invocation) {
        feedback.send(invocation.sender(), "general.commands.usage");
    }
}