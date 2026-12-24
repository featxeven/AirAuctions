package com.ftxeven.airauctions.command;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.command.ConfiguredCommand;
import com.ftxeven.airauctions.core.command.argument.DurationUnits;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.List;
import java.util.Map;

// the base of every player command
public abstract class BaseCommand extends ConfiguredCommand {

    private final Context ctx;
    private final String key;

    protected BaseCommand(Context ctx,
                          String key) {
        super(() -> ctx.configs().commands().spec(key), ctx.completer());
        this.ctx = ctx;
        this.key = key;
    }

    @Override
    public String permission() {
        return Permissions.command(key);
    }

    // Shared dependencies

    protected final String key() {
        return key;
    }

    protected final ConfigManager configs() {
        return ctx.configs();
    }

    protected final Messenger messenger() {
        return ctx.messenger();
    }

    protected final ServiceManager services() {
        return ctx.services();
    }

    protected final GuiManager guis() {
        return ctx.guis();
    }

    protected final Feedback feedback() {
        return ctx.feedback();
    }

    protected final Targets targets() {
        return ctx.targets();
    }

    protected final DurationUnits durations() {
        return ctx.durations();
    }

    // GUIs

    protected final boolean guiEnabled(String guiId) {
        return guis().definition(guiId)
                .map(gui -> gui.settings().enabled())
                .orElse(false);
    }

    protected final void openGui(Player viewer,
                                 String guiId,
                                 Map<String, Object> attributes) {
        openGui(viewer, guiId, Map.of(), attributes);
    }

    protected final void openGui(Player viewer,
                                 String guiId,
                                 Map<String, String> placeholders,
                                 Map<String, Object> attributes) {
        guis().open(viewer, guiId, placeholders, OpenOptions.entry(attributes, List.of()));
    }

    // Messaging

    protected final void sendUsage(Invocation invocation) {
        CommandSender sender = invocation.sender();
        feedback().incorrectUsage(sender, invocation.format(usage(sender)));
    }

    protected final String formatSeconds(int seconds) {
        return TimeFormatter.duration(Duration.ofSeconds(seconds), configs().main().formatting(), configs().lang());
    }

    // a negative timeout never expires
    protected final String formatTimeout(int seconds) {
        return seconds < 0 ? configs().lang().get("placeholders.never").getFirst() : formatSeconds(seconds);
    }

    // Types

    public record Context(ConfigManager configs,
                          Messenger messenger,
                          ServiceManager services,
                          GuiManager guis,
                          Feedback feedback,
                          Targets targets,
                          TabCompleteEngine completer,
                          DurationUnits durations) {}
}