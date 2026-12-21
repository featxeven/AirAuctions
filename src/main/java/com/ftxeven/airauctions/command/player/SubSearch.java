package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.SessionKeys;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

public final class SubSearch extends BaseCommand {

    private static final String KEY = "search";

    private final GuiManager guis;

    public SubSearch(Context ctx,
                     GuiManager guis) {
        super(ctx, KEY);
        this.guis = guis;
    }

    @Override
    public boolean playerOnly() { return true; }

    @Override
    public int minArgs() { return 1; }

    @Override
    public int maxArgs() { return -1; }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        Player player = (Player) sender;
        String query = services().search().normalize(String.join(" ", args));

        if (services().notices().report(player, services().search().validate(query))) {
            return;
        }

        Map<String, Object> attributes = query != null
                ? Map.of(SessionKeys.SEARCH_QUERY, query)
                : Map.of();

        guis.open(player, GuiIds.SEARCH, Map.of(), OpenOptions.entry(attributes, List.of()));
    }
}