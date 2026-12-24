package com.ftxeven.airauctions.core.message;

import com.ftxeven.airauctions.core.animation.AnimationManager;
import com.ftxeven.airauctions.util.Placeholders;
import com.ftxeven.airauctions.util.Scheduler;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;

public final class Messenger {

    // a broadcast's audience when nobody is left out
    public static final Predicate<Player> EVERYONE = player -> true;

    // a 'startTick' for text whose animations have no earlier start
    public static final long NOW = -1;

    private final AnimationManager animations;
    private final Logger logger;
    private final BossBars bossBars;
    private final MessageRenderer renderer;
    private final Titles titles;

    public Messenger(Logger logger,
                     AnimationManager animations) {
        this.animations = animations;
        this.logger = logger;
        this.bossBars = new BossBars(animations, logger);
        this.titles = new Titles(animations, logger);
        this.renderer = new MessageRenderer(animations, titles, bossBars, logger);
    }

    public Titles titles() {
        return titles;
    }

    // Sending

    // does nothing without a target, so Bukkit.getPlayer(uuid) can be handed straight in
    public void send(@Nullable CommandSender target,
                     Message message) {
        if (target != null) {
            deliver(target, message, reader(message));
        }
    }

    // the online players 'audience' accepts, and always the console
    public void broadcast(Message message,
                          Predicate<Player> audience) {
        Function<CommandSender, Content> reader = reader(message);

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (audience.test(player)) {
                deliver(player, message, reader);
            }
        }

        deliver(Bukkit.getConsoleSender(), message, reader);
    }

    public void sendComponent(CommandSender target,
                              Component component) {
        onThread(target, () -> target.sendMessage(component));
    }

    // for a caller that places the chat text itself, such as a chat renderer: the tags run, the rest is handed back
    public Component compose(CommandSender viewer,
                             Message message) {
        Content content = reader(message).apply(viewer);
        long now = animations.currentTick();

        onThread(viewer, () -> renderer.tags(viewer, content.tags(), message.slot()));

        return Component.join(JoinConfiguration.newlines(), content.chat().stream()
                .filter(line -> !line.isEmpty())
                .map(line -> MessageRenderer.component(animations.resolve(line, now), message.inserts(), logger))
                .toList());
    }

    // Rendering (item names and lore, GUI titles)

    public Component renderLine(@Nullable CommandSender viewer,
                                String line,
                                Map<String, String> placeholders,
                                long startTick) {
        String text = Placeholders.apply(viewer, line, placeholders);
        long start = startTick == NOW ? animations.currentTick() : startTick;

        return MessageRenderer.component(animations.resolve(text, start), Map.of(), logger)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public List<Component> renderLines(@Nullable CommandSender viewer,
                                       List<String> lines,
                                       Map<String, String> placeholders,
                                       long startTick) {
        return lines.stream()
                .map(line -> renderLine(viewer, line, placeholders, startTick))
                .toList();
    }

    // a line without its tags and formatting
    public String plain(String line,
                        Map<String, String> placeholders) {
        String rest = MessageTag.scan(Placeholders.expandReferences(line), UnaryOperator.identity(), logger, tag -> {});

        return MiniText.plain(renderLine(null, rest, placeholders, NOW));
    }

    // for bars that aren't part of a message, such as persistent ones
    public BossBars bossBars() {
        return bossBars;
    }

    // Internals

    // what 'message' says to each viewer. About a subject it's the same for all, so it is read once, here and now
    private Function<CommandSender, Content> reader(Message message) {
        Player subject = message.subject();

        if (subject == null) {
            return viewer -> read(viewer, message);
        }

        Content content = read(subject, message);
        return viewer -> content;
    }

    private Content read(CommandSender viewer,
                         Message message) {
        UnaryOperator<String> resolve = text -> Placeholders.apply(viewer, text, message.placeholders());
        List<MessageTag> tags = new ArrayList<>();
        List<String> chat = new ArrayList<>(message.lines().size());

        for (String line : message.lines()) {
            String rest = MessageTag.scan(Placeholders.expandReferences(line), resolve, logger, tags::add);
            chat.add(resolve.apply(rest));
        }

        return new Content(tags, chat);
    }

    private void deliver(CommandSender target,
                         Message message,
                         Function<CommandSender, Content> reader) {
        onThread(target, () -> {
            Content content = reader.apply(target);

            renderer.tags(target, content.tags(), message.slot());
            content.chat().forEach(line -> renderer.chat(target, line, message.inserts()));
        });
    }

    // straight away when already on the target's thread
    private static void onThread(CommandSender target,
                                 Runnable task) {
        if (target instanceof Player player && !Bukkit.isOwnedByCurrentRegion(player)) {
            Scheduler.runEntity(player, task);
        } else {
            task.run();
        }
    }

    // Types

    // what to send. 'subject' is whose placeholders it speaks with (null: each reader's own), 'slot' where its
    // boss bar goes, 'inserts' the <tags> that stand for ready-made components
    public record Message(List<String> lines,
                          Map<String, String> placeholders,
                          @Nullable Player subject,
                          String slot,
                          Map<String, Component> inserts) {

        public static final String DEFAULT_SLOT = "message";

        public static Message of(List<String> lines,
                                 Map<String, String> placeholders) {
            return new Message(lines, placeholders, null, DEFAULT_SLOT, Map.of());
        }

        public Message about(Player subject) {
            return new Message(lines, placeholders, subject, slot, inserts);
        }

        public Message inSlot(String slot) {
            return new Message(lines, placeholders, subject, slot, inserts);
        }

        public Message inserting(String tag,
                                 Component component) {
            Map<String, Component> added = new HashMap<>(inserts);
            added.put(tag, component);

            return new Message(lines, placeholders, subject, slot, Map.copyOf(added));
        }
    }

    // a message once read: what it does, and what it says in chat
    private record Content(List<MessageTag> tags,
                           List<String> chat) {}
}