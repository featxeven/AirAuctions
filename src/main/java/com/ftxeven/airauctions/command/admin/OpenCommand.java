package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

public final class OpenCommand implements CommandHandler {

    private static final List<String> FILTERS = List.of("category", "type", "economy");
    private static final List<String> SORTS = List.of("active", "unclaimed", "history");
    private static final int MAX_SUGGESTIONS = 20;

    private final AirAuctions plugin;
    private final Feedback feedback;

    public OpenCommand(AirAuctions plugin,
                       Feedback feedback) {
        this.plugin = plugin;
        this.feedback = feedback;
    }

    @Override
    public String name() {
        return "open";
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.between(2, 7);
    }

    @Override
    public String usage(CommandSender sender) {
        return "/%label% %sublabel% <gui-id> <player> [category] [type] [economy] [sort] [target]";
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String guiId = invocation.args()[0];

        if (!plugin.guis().ids().contains(guiId)) {
            feedback.send(sender, "errors.access.gui-not-found", Map.of("gui", guiId));
            return;
        }

        String viewerName = invocation.args()[1];
        Player viewer = Bukkit.getPlayerExact(viewerName);

        if (viewer == null) {
            feedback.playerNotOnline(sender, viewerName);
            return;
        }

        Map<String, Object> attributes = readAttributes(invocation);
        Map<String, String> placeholders = new HashMap<>();
        String targetName = invocation.arg(6);

        if (targetName != null) {
            Optional<PlayerData> target = plugin.services().players().findByName(targetName);

            if (target.isEmpty()) {
                feedback.unknownPlayer(sender, targetName);
                return;
            }

            attributes.put(GuiSession.ATTR_TARGET, target.get().uuid());
            placeholders.put("seller", target.get().name());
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
        Collection<String> candidates = switch (args.length) {
            case 1 -> plugin.guis().ids();
            case 2, 7 -> Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
            case 3, 4, 5 -> ListingOptions.filters(plugin.configs(), FILTERS.get(args.length - 3)).keySet();
            case 6 -> sortKeys();
            default -> List.of();
        };

        return TabSources.matching(candidates, args[args.length - 1], MAX_SUGGESTIONS);
    }

    private static Map<String, Object> readAttributes(Invocation invocation) {
        Map<String, Object> attributes = new HashMap<>();

        for (int i = 0; i < FILTERS.size(); i++) {
            String value = invocation.arg(2 + i);

            if (value != null) {
                attributes.put(SessionKeys.filter(FILTERS.get(i)), value);
            }
        }

        // one sort argument, for whichever dimension the GUI sorts by
        String sort = invocation.arg(5);

        if (sort != null) {
            SORTS.forEach(dimension -> attributes.put(SessionKeys.sort(dimension), sort));
        }

        return attributes;
    }

    private Set<String> sortKeys() {
        var sort = plugin.configs().main().listings().sort();

        Set<String> keys = new LinkedHashSet<>(sort.active().keySet());
        keys.addAll(sort.unclaimed().keySet());
        keys.addAll(sort.history().keySet());

        return keys;
    }
}