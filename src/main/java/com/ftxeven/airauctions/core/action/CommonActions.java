package com.ftxeven.airauctions.core.action;

import com.ftxeven.airauctions.core.command.CommandExecution;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.core.message.Placeholders;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Logger;

// the actions that work wherever actions run. Args arrive as written: text keeps every space, and whatever reads
// them as parameters or commands strips them itself
public final class CommonActions {

    private static final String TO = "to:";

    private CommonActions() {
    }

    // 'targets' answers who a 'to:<token>' reaches
    public static Map<String, ActionHandler<ActionScope>> all(Targets targets) {
        return Map.of(
                "message", addressed(targets, (context, args) -> send(context, voiced(context, args))),
                "broadcast", (context, args) -> context.messenger().broadcast(
                        Message.of(List.of(filled(context, context.expand(args))), context.display())
                                .inSlot(context.slot()),
                        Messenger.EVERYONE),
                "sound", stripped(addressed(targets, (context, args) ->
                        send(context, "<sound:" + args.strip().replaceAll("\\s+", ":") + ">"))),
                "actionbar", addressed(targets, (context, args) ->
                        send(context, tag("actionbar", voiced(context, args)))),
                "subtitle", addressed(targets, (context, args) -> screen("subtitle", context, args)),
                "title", addressed(targets, (context, args) -> screen("title", context, args)),
                "bossbar", addressed(targets, CommonActions::bossBar),
                "console", ActionHandler.awaited((context, args) ->
                        CommandExecution.asConsole(context.resolve(args.strip()))),
                "player", ActionHandler.awaited(CommonActions::asPlayer));
    }

    // for args that are parameters rather than text
    private static ActionHandler<ActionScope> stripped(ActionHandler<ActionScope> action) {
        return (context, args) -> action.execute(context, args.strip());
    }

    // "to:<name|selector> ..." shows it to others instead of the sender, only to players online
    private static ActionHandler<ActionScope> addressed(Targets targets,
                                                        ActionHandler<ActionScope> action) {
        return (context, args) -> {
            if (!args.regionMatches(true, 0, TO, 0, TO.length())) {
                action.execute(context, context.expand(args));
                return;
            }

            String[] parts = args.substring(TO.length()).split(" ", 2);
            String text = parts.length > 1 ? context.expand(parts[1]) : "";

            for (Player recipient : targets.online(context.resolve(parts[0]).trim())) {
                action.execute(new Redirected(context, recipient), text);
            }
        };
    }

    // [title] text  OR  [title] 'text' <fadeIn:#> <stay:#> <fadeOut:#>, and [subtitle] the same
    private static void screen(String name,
                               ActionScope context,
                               String args) {
        TimedArgs timed = TimedArgs.read(args);

        send(context, tag(name, voiced(context, timed.text()),
                timed.ticks("fadein", context),
                timed.ticks("stay", context),
                timed.ticks("fadeout", context)));
    }

    // [bossbar] text  OR  [bossbar] 'text' <duration:#> <color:X> <overlay:X> <progress:#> <countdown:BOOL>
    private static void bossBar(ActionScope context,
                                String args) {
        TimedArgs timed = TimedArgs.read(args);

        send(context, tag("bossbar", voiced(context, timed.text()),
                timed.ticks("duration", context),
                timed.get("color", ""),
                timed.get("overlay", ""),
                timed.get("progress", ""),
                timed.get("countdown", "")));
    }

    private static CompletableFuture<Void> asPlayer(ActionScope context,
                                                    String args) {
        if (context.sender() instanceof Player player) {
            return CommandExecution.asPlayer(player, context.resolve(args.strip()));
        }

        context.logger().warning("[player] action on " + context.origin() + " has no player to run as");
        return CompletableFuture.completedFuture(null);
    }

    // placeholders filled in as the run's own sender sees them
    private static String filled(ActionScope context,
                                 String text) {
        return Placeholders.apply(context.sender(), text, context.display());
    }

    // someone other than the sender gets it filled in first, so it still speaks of the sender
    private static String voiced(ActionScope context,
                                 String text) {
        return context instanceof Redirected redirected ? filled(redirected.of(), text) : text;
    }

    private static void send(ActionScope context,
                             String line) {
        context.messenger().send(context.sender(),
                Message.of(List.of(line), context.display()).inSlot(context.slot()));
    }

    private static String tag(String name,
                              String text,
                              String... params) {
        String tail = params.length > 0 ? ":" + String.join(":", params) : "";

        return "<" + name + ":'" + ActionArgs.escape(text) + "'" + tail + ">";
    }

    // the same run, shown to someone else
    private record Redirected(ActionScope of,
                              CommandSender sender) implements ActionScope {

        @Override
        public Messenger messenger() {
            return of.messenger();
        }

        @Override
        public Logger logger() {
            return of.logger();
        }

        @Override
        public Map<String, String> placeholders() {
            return of.placeholders();
        }

        @Override
        public Map<String, String> display() {
            return of.display();
        }

        @Override
        public Function<String, String> flagResolver() {
            return of.flagResolver();
        }

        @Override
        public String origin() {
            return of.origin();
        }

        @Override
        public String expand(String text) {
            return of.expand(text);
        }

        @Override
        public int ticksPerUnit() {
            return of.ticksPerUnit();
        }

        @Override
        public String slot() {
            return of.slot();
        }
    }
}