package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.flag.FlagGate;
import com.ftxeven.airauctions.gui.BaseGui;
import com.ftxeven.airauctions.gui.impl.SearchGui;
import com.ftxeven.airauctions.service.listing.ValidationResult;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.HashMap;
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

        String normalized = services().search().normalize(String.join(" ", args));
        ValidationResult validation = services().search().validate(normalized);

        if (validation instanceof ValidationResult.QueryTooLong tooLong) {
            messenger().send(
                    player,
                    configs().lang().get("errors.limits.search-too-long"),
                    Map.of(
                            "length", String.valueOf(tooLong.length()),
                            "limit", String.valueOf(tooLong.limit())
                    )
            );
            return;
        }

        Map<String, Object> attributes = new HashMap<>();
        if (normalized != null) {
            attributes.put(BaseGui.ATTR_SEARCH_QUERY, normalized);
        }

        guis.open(
                player,
                SearchGui.ID,
                new HashMap<>(),
                new OpenOptions(
                        FlagGate.NO_FLAGS,
                        attributes,
                        OpenOptions.Kind.ENTRY,
                        List.of()
                )
        );
    }
}