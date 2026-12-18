package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.flag.FlagGate;
import com.ftxeven.airauctions.gui.BaseGui;
import com.ftxeven.airauctions.model.PlayerData;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class SubOpen extends BaseCommand {

    private static final String KEY = "open";

    private final GuiManager guis;

    public SubOpen(Context ctx,
                   GuiManager guis) {
        super(ctx, KEY);
        this.guis = guis;
    }

    @Override
    public int minArgs() { return 2; }

    @Override
    public int maxArgs() { return 7; }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        String guiId = args[0];

        if (!guis.ids().contains(guiId)) {
            messenger().send(
                    sender,
                    configs().lang().get("errors.access.gui-not-found"),
                    Map.of("gui", guiId)
            );
            return;
        }

        Optional<Player> found = requireFound(
                Optional.ofNullable(Bukkit.getPlayerExact(args[1])),
                sender,
                args[1]
        );

        if (found.isEmpty()) {
            return;
        }

        Player viewer = found.get();
        Map<String, Object> attributes = filterAttributes(args);

        if (args.length > 6) {
            resolveTarget(
                    sender,
                    args[6],
                    target -> open(viewer, guiId, attributes, target)
            );
            return;
        }

        open(viewer, guiId, attributes, null);
    }

    // Filter/sort attribute keys are project-specific (auction dimensions) - still BaseGui's.

    private Map<String, Object> filterAttributes(String[] args) {
        Map<String, Object> attributes = new HashMap<>();

        putIfPresent(attributes, BaseGui.ATTR_FILTER_CATEGORY, args, 2);
        putIfPresent(attributes, BaseGui.ATTR_FILTER_TYPE, args, 3);
        putIfPresent(attributes, BaseGui.ATTR_FILTER_ECONOMY, args, 4);

        if (args.length > 5) {
            String sort = args[5];

            attributes.put(BaseGui.sortAttribute("active"), sort);
            attributes.put(BaseGui.sortAttribute("unclaimed"), sort);
            attributes.put(BaseGui.sortAttribute("history"), sort);
        }

        return attributes;
    }

    private void open(Player viewer,
                      String guiId,
                      Map<String, Object> attributes,
                      @Nullable PlayerData target) {
        Map<String, String> placeholders = new HashMap<>();

        if (target != null) {
            attributes.put(GuiSession.ATTR_TARGET, target.uuid());
            placeholders.put("seller", target.name());
        }

        guis.open(
                viewer,
                guiId,
                placeholders,
                new OpenOptions(
                        FlagGate.NO_FLAGS,
                        attributes,
                        OpenOptions.Kind.ENTRY,
                        List.of()
                )
        );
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