package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.service.Outcome;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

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

        switch (services().validator().checkSearch(String.join(" ", invocation.args()))) {
            case Outcome.Denied<String> denied -> services().notices().send(player, denied.denial());
            case Outcome.Ok<String> search -> openSearch(player, search.value());
        }
    }

    private void openSearch(Player player,
                            @Nullable String query) {
        Map<String, Object> attributes = query != null ? Map.of(SessionKeys.SEARCH_QUERY, query) : Map.of();
        openGui(player, GuiIds.SEARCH, attributes);
    }
}