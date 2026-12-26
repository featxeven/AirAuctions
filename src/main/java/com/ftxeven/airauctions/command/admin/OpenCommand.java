package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.argument.FlagTokens;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

final class OpenCommand extends Subcommand {

    private static final List<String> FILTERS = List.of("category", "type", "economy");
    private static final List<String> SORTS = List.of("active", "unclaimed", "history");
    private static final int MAX_ARGS = 2 + FILTERS.size() + 2; // <gui-id> <player>, the filters, -sort and -target
    private static final int MAX_SUGGESTIONS = 20;

    private final AirAuctions plugin;
    private final Targets targets;
    private final List<FlagTokens.Flag<String>> filters;
    private final FlagTokens.Flag<String> sort;
    private final FlagTokens.Flag<String> target;
    private final List<FlagTokens.Flag<?>> flags;

    OpenCommand(AirAuctions plugin,
                Feedback feedback,
                Targets targets) {
        super(feedback, "open",
                "<gui-id> <player> [-category:id] [-type:id] [-economy:id] [-sort:id] [-target:name]",
                Arity.between(2, MAX_ARGS));
        this.plugin = plugin;
        this.targets = targets;
        this.filters = FILTERS.stream()
                .map(dimension -> FlagTokens.Flag.text(dimension, () -> filterIds(dimension)))
                .toList();
        this.sort = FlagTokens.Flag.text("sort", this::sortIds);
        this.target = FlagTokens.Flag.text("target", Subcommand::onlineNames);
        this.flags = Stream.<FlagTokens.Flag<?>>concat(filters.stream(), Stream.of(sort, target)).toList();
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

        if (!(FlagTokens.parse(args, 2, flags) instanceof FlagTokens.Result.Parsed(FlagTokens.Values values))) {
            sendUsage(invocation);
            return;
        }

        String targetName = values.get(target);

        if (targetName == null) {
            show(viewer, guiId, values, null);
        } else {
            targets.find(sender, targetName, known -> show(viewer, guiId, values, known));
        }
    }

    private void show(Player viewer,
                      String guiId,
                      FlagTokens.Values values,
                      @Nullable Targets.Known known) {
        Map<String, Object> attributes = new HashMap<>();
        Map<String, String> placeholders = new HashMap<>();

        for (FlagTokens.Flag<String> filter : filters) {
            String value = values.get(filter);

            if (value != null) {
                attributes.put(SessionKeys.filter(filter.key()), value);
            }
        }

        // one sort flag, for whichever dimension the GUI sorts by
        String order = values.get(sort);

        if (order != null) {
            SORTS.forEach(dimension -> attributes.put(SessionKeys.sort(dimension), order));
        }

        if (known != null) {
            attributes.put(GuiSession.ATTR_TARGET, known.uuid());
            placeholders.put("seller", known.name());
        }

        // the viewer may not be the sender: open on the viewer's own thread
        Scheduler.runEntity(viewer, () -> plugin.guis().open(
                viewer,
                guiId,
                placeholders,
                OpenOptions.entry(attributes, List.of())));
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
            default -> FlagTokens.suggest(args, 2, flags);
        };
    }

    private List<String> filterIds(String dimension) {
        return List.copyOf(ListingOptions.filters(plugin.configs(), dimension).keySet());
    }

    private List<String> sortIds() {
        return SORTS.stream()
                .flatMap(dimension -> ListingOptions.sorts(plugin.configs(), dimension).keySet().stream())
                .distinct()
                .toList();
    }
}