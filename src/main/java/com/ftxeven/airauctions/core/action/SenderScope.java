package com.ftxeven.airauctions.core.action;

import com.ftxeven.airauctions.core.command.argument.DurationUnits;
import com.ftxeven.airauctions.core.gui.render.Lines;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.core.message.MiniText;
import com.ftxeven.airauctions.util.Placeholders;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

// a run on behalf of a command sender, outside any GUI. Filled before it runs, then only read.
// Title and boss bar times are written in seconds
public final class SenderScope implements ActionScope {

    // what only some runs have, such as a command's args
    public interface Extras {

        Extras NONE = new Extras() {};

        default String expand(String text) {
            return text;
        }

        // null when 'key' isn't one of these
        default @Nullable String placeholder(String key) {
            return null;
        }
    }

    private final CommandSender sender;
    private final Messenger messenger;
    private final Logger logger;
    private final String origin;
    private final Map<String, String> placeholders = new LinkedHashMap<>();
    private final Map<String, String> display = new LinkedHashMap<>();
    private final Map<String, List<UUID>> members = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private Function<String, String> flags = Lines.NO_FLAGS;
    private @Nullable Function<String, List<Player>> recipients;
    private Extras extras = Extras.NONE;
    private String slot = Message.DEFAULT_SLOT;

    public SenderScope(CommandSender sender,
                       Messenger messenger,
                       Logger logger,
                       String origin) {
        this.sender = sender;
        this.messenger = messenger;
        this.logger = logger;
        this.origin = origin;
    }

    // Filling

    public SenderScope put(String key,
                           String value) {
        placeholders.put(key, value);
        display.put(key, value);
        return this;
    }

    public SenderScope put(Map<String, String> values) {
        placeholders.putAll(values);
        display.putAll(values);
        return this;
    }

    // for anything that writes its own placeholders into a map
    public SenderScope put(Consumer<Map<String, String>> writer) {
        Map<String, String> values = new LinkedHashMap<>();
        writer.accept(values);

        return put(values);
    }

    // typed by a player: as written for commands and conditions. Where shown, tags are escaped and '%' is
    // broken up, so it can't bring placeholders of its own
    public SenderScope putTyped(String key,
                                String value) {
        placeholders.put(key, value);
        display.put(key, MiniText.mini().escapeTags(value).replace("%", "%\u200B"));
        return this;
    }

    // takes over what 'other' has and this doesn't
    public SenderScope inherit(SenderScope other) {
        other.placeholders.forEach(placeholders::putIfAbsent);
        other.display.forEach(display::putIfAbsent);
        return this;
    }

    // who an 'each: <name>' block goes through
    public SenderScope members(String name,
                               List<UUID> ids) {
        members.put(name, List.copyOf(ids));
        return this;
    }

    public SenderScope flags(Function<String, String> flags) {
        this.flags = flags;
        return this;
    }

    public SenderScope recipientsBy(Function<String, List<Player>> recipients) {
        this.recipients = recipients;
        return this;
    }

    public SenderScope extras(Extras extras) {
        this.extras = extras;
        return this;
    }

    // the slot of this run's boss bars, so they only replace their own
    public SenderScope bossBar(String slot) {
        this.slot = slot;
        return this;
    }

    // the same run with its own placeholders, such as one round of an 'each'
    public SenderScope copy() {
        SenderScope copy = new SenderScope(sender, messenger, logger, origin)
                .flags(flags)
                .extras(extras)
                .bossBar(slot);

        copy.recipients = recipients;
        copy.placeholders.putAll(placeholders);
        copy.display.putAll(display);
        copy.members.putAll(members);

        return copy;
    }

    // Reading

    public Extras extras() {
        return extras;
    }

    public List<UUID> members(String name) {
        return members.getOrDefault(name, List.of());
    }

    // text as players see it
    public String render(String text) {
        return Placeholders.apply(sender, expand(text), display);
    }

    @Override
    public Function<String, String> placeholderResolver() {
        Function<String, String> plain = Placeholders.resolver(sender, placeholders);

        return key -> {
            String extra = extras.placeholder(key);
            return extra != null ? extra : plain.apply(key);
        };
    }

    @Override
    public String expand(String text) {
        return extras.expand(text);
    }

    @Override
    public List<Player> recipients(String token) {
        return recipients != null ? recipients.apply(token) : ActionScope.super.recipients(token);
    }

    @Override
    public CommandSender sender() {
        return sender;
    }

    @Override
    public Messenger messenger() {
        return messenger;
    }

    @Override
    public Logger logger() {
        return logger;
    }

    @Override
    public Map<String, String> placeholders() {
        return placeholders;
    }

    @Override
    public Map<String, String> display() {
        return display;
    }

    @Override
    public Function<String, String> flagResolver() {
        return flags;
    }

    @Override
    public String origin() {
        return origin;
    }

    @Override
    public String slot() {
        return slot;
    }

    @Override
    public int ticksPerUnit() {
        return (int) DurationUnits.TICKS_PER_SECOND;
    }
}