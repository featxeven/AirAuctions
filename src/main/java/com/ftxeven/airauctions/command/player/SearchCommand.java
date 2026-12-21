package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.SessionKeys;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;

public final class SearchCommand extends BaseCommand {

    public SearchCommand(Context ctx) {
        super(ctx, "search");
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.atLeast(1);
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        String query = services().search().normalize(String.join(" ", invocation.args()));

        if (services().notices().report(player, services().search().validate(query))) {
            return;
        }

        Map<String, Object> attributes = query != null ? Map.of(SessionKeys.SEARCH_QUERY, query) : Map.of();
        openGui(player, GuiIds.SEARCH, attributes);
    }
}