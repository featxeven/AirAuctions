package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.argument.FlagTokens;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.stream.Stream;

final class OpenCommand extends Subcommand {

    private static final List<String> FILTERS = List.of("category", "type", "economy");
    private static final List<String> SORTS = List.of("active", "unclaimed", "history");
    private static final List<FlagTokens.Flag> FLAGS = Stream.concat(FILTERS.stream(), Stream.of("sort", "target"))
            .map(FlagTokens.Flag::any)
            .toList();
    private static final int MAX_SUGGESTIONS = 20;

    private final AirAuctions plugin;
    private final Targets targets;

    OpenCommand(AirAuctions plugin,
                Feedback feedback,
                Targets targets) {
        super(feedback, "open",
                "<gui-id> <player> [-category:id] [-type:id] [-economy:id] [-sort:id] [-target:name]",
                Arity.between(2, 2 + FLAGS.size()));
        this.plugin = plugin;
        this.targets = targets;
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String[] args = invocation.args();
        String guiId = args[0];

        if (!plugin.guis().ids().contains(guiId)) {
            feedback.send(sender, "errors.access.gui-not-found", Map.of("gui", guiId));
            return;
        }

        Player viewer = Bukkit.getPlayerExact(args[1]);

        if (viewer == null) {
            feedback.playerNotOnline(sender, args[1]);
            return;
        }

        readFlags(args, 2, FLAGS).ifPresentOrElse(
                flags -> open(sender, viewer, guiId, flags),
                () -> sendUsage(invocation));
    }

    private void open(CommandSender sender,
                      Player viewer,
                      String guiId,
                      Map<String, String> flags) {
        String targetName = flags.get("target");

        if (targetName == null) {
            show(viewer, guiId, flags, null);
        } else {
            targets.find(sender, targetName, target -> show(viewer, guiId, flags, target));
        }
    }

    private void show(Player viewer,
                      String guiId,
                      Map<String, String> flags,
                      @Nullable Targets.Known target) {
        Map<String, Object> attributes = new HashMap<>();
        Map<String, String> placeholders = new HashMap<>();

        for (String filter : FILTERS) {
            String value = flags.get(filter);

            if (value != null) {
                attributes.put(SessionKeys.filter(filter), value);
            }
        }

        // one sort flag, for whichever dimension the GUI sorts by
        String sort = flags.get("sort");

        if (sort != null) {
            SORTS.forEach(dimension -> attributes.put(SessionKeys.sort(dimension), sort));
        }

        if (target != null) {
            attributes.put(GuiSession.ATTR_TARGET, target.uuid());
            placeholders.put("seller", target.name());
        }

        // the viewer may not be the sender: open on the viewer's own thread
        Scheduler.runEntity(viewer, () -> plugin.guis().open(
                viewer,
                guiId,
                placeholders,
                OpenOptions.entry(attributes, List.of())
        ));
    }

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        return super.tabComplete(sender, args).stream().limit(MAX_SUGGESTIONS).toList();
    }

    @Override
    protected Collection<String> suggestions(CommandSender sender,
                                             String[] args) {
        return switch (args.length) {
            case 1 -> plugin.guis().ids();
            case 2 -> onlineNames();
            default -> suggestFlags(args, 2, FLAGS, this::values);
        };
    }

    private List<String> values(String flag) {
        return switch (flag) {
            case "target" -> onlineNames();
            case "sort" -> List.copyOf(sortKeys());
            default -> FILTERS.contains(flag)
                    ? List.copyOf(ListingOptions.filters(plugin.configs(), flag).keySet())
                    : List.of();
        };
    }

    private Set<String> sortKeys() {
        var sort = plugin.configs().main().listings().sort();

        Set<String> keys = new LinkedHashSet<>(sort.active().keySet());
        keys.addAll(sort.unclaimed().keySet());
        keys.addAll(sort.history().keySet());

        return keys;
    }
}