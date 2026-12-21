package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.CommandDispatcher;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.model.PlayerData;
import com.ftxeven.airauctions.permission.Permissions;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class SubOpen implements CommandHandler {

    static final String USAGE =
            "/airauctions open <gui-id> <player> [category] [type] [economy] [sort] [target]";

    private static final int MAX_SUGGESTIONS = 20;

    private final AirAuctions plugin;

    public SubOpen(AirAuctions plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "open";
    }

    @Override
    public String permission() {
        return Permissions.ADMIN;
    }

    @Override
    public int minArgs() {
        return 2;
    }

    @Override
    public int maxArgs() {
        return 7;
    }

    @Override
    public String usage() {
        return USAGE;
    }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        GuiManager guis = plugin.guis();

        String guiId = args[0];
        if (!guis.ids().contains(guiId)) {
            plugin.messenger().send(
                    sender,
                    plugin.configs().lang().get("errors.access.gui-not-found"),
                    Map.of("gui", guiId)
            );
            return;
        }

        Player viewer = Bukkit.getPlayerExact(args[1]);
        if (viewer == null) {
            plugin.messenger().send(
                    sender,
                    plugin.configs().lang().get("errors.access.player-not-found"),
                    Map.of("player", args[1])
            );
            return;
        }

        Map<String, Object> attributes = new HashMap<>();

        putIfPresent(attributes, SessionKeys.filter("category"), args, 2);
        putIfPresent(attributes, SessionKeys.filter("type"), args, 3);
        putIfPresent(attributes, SessionKeys.filter("economy"), args, 4);

        // One sort argument, applied to whichever dimension the GUI sorts by
        putIfPresent(attributes, SessionKeys.sort("active"), args, 5);
        putIfPresent(attributes, SessionKeys.sort("unclaimed"), args, 5);
        putIfPresent(attributes, SessionKeys.sort("history"), args, 5);

        Map<String, String> placeholders = new HashMap<>();

        if (args.length > 6) {
            Optional<PlayerData> target = plugin.services().players().findByName(args[6]);
            if (target.isEmpty()) {
                plugin.messenger().send(
                        sender,
                        plugin.configs().lang().get("errors.access.player-never-joined"),
                        Map.of("player", args[6])
                );
                return;
            }

            attributes.put(GuiSession.ATTR_TARGET, target.get().uuid());
            placeholders.put("seller", target.get().name());
        }

        guis.open(viewer, guiId, placeholders, OpenOptions.entry(attributes, List.of()));
    }

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        List<String> candidates = switch (args.length) {
            case 1 -> List.copyOf(plugin.guis().ids());
            case 2, 7 -> onlinePlayerNames();
            case 3 -> filterKeys("category");
            case 4 -> filterKeys("type");
            case 5 -> filterKeys("economy");
            case 6 -> allSortKeys();
            default -> List.of();
        };

        List<String> matches = CommandDispatcher.filterPrefix(
                candidates,
                args[args.length - 1]
        );

        return matches.size() > MAX_SUGGESTIONS
                ? matches.subList(0, MAX_SUGGESTIONS)
                : matches;
    }

    private List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }

        return names;
    }

    private List<String> filterKeys(String dimension) {
        return List.copyOf(ListingOptions.filters(plugin.configs(), dimension).keySet());
    }

    private List<String> allSortKeys() {
        var sort = plugin.configs().main().listings().sort();

        Set<String> keys = new LinkedHashSet<>();
        keys.addAll(sort.active().keySet());
        keys.addAll(sort.unclaimed().keySet());
        keys.addAll(sort.history().keySet());

        return List.copyOf(keys);
    }

    private void putIfPresent(Map<String, Object> attributes,
                              String key,
                              String[] args,
                              int index) {
        if (index < args.length) {
            attributes.put(key, args[index]);
        }
    }
}