package com.ftxeven.airauctions.core.command;

import com.ftxeven.airauctions.core.command.tabcomplete.TabCompleteEngine;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.function.Supplier;

// a command whose name, aliases, usage and tab-complete come from a CommandSpec, read live
public abstract class ConfiguredCommand implements CommandHandler {

    private final Supplier<CommandSpec> spec;
    private final TabCompleteEngine completer;

    protected ConfiguredCommand(Supplier<CommandSpec> spec,
                                TabCompleteEngine completer) {
        this.spec = spec;
        this.completer = completer;
    }

    protected final CommandSpec spec() {
        return spec.get();
    }

    @Override
    public String name() {
        return spec().name();
    }

    @Override
    public List<String> aliases() {
        return spec().aliases();
    }

    @Override
    public boolean enabled() {
        return spec().enabled();
    }

    @Override
    public String usage(CommandSender sender) {
        return spec().usage();
    }

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        return completer.complete(sender, spec(), permission(), args);
    }
}