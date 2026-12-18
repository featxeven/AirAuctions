package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.command.Scopes.Scope;
import com.ftxeven.airauctions.command.Scopes.ScopeAccess;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.flag.FlagGate;
import com.ftxeven.airauctions.gui.impl.ActiveGui;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SubPlayer extends BaseCommand {

    private static final String KEY = "player";
    private static final ScopeAccess ACCESS = ScopeAccess.namedOnly();

    private final GuiManager guis;

    public SubPlayer(Context ctx,
                     GuiManager guis) {
        super(ctx, KEY);
        this.guis = guis;
    }

    @Override
    public boolean playerOnly() { return true; }

    @Override
    public int minArgs() { return 1; }

    @Override
    public int maxArgs() { return 1; }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        Player player = (Player) sender;

        resolveScope(sender, args[0], ACCESS, scope -> {
            if (!(scope instanceof Scope.Single target)) {
                return;
            }

            if (target.self()) {
                guis.open(player, ActiveGui.SELF_ID, new HashMap<>(), OpenOptions.DEFAULT);
                return;
            }

            Map<String, String> placeholders = new HashMap<>();
            placeholders.put(
                    "seller",
                    target.name()
            );

            Map<String, Object> attributes = new HashMap<>();
            attributes.put(
                    GuiSession.ATTR_TARGET,
                    target.uuid()
            );

            guis.open(
                    player,
                    ActiveGui.TARGET_ID,
                    placeholders,
                    new OpenOptions(
                            FlagGate.NO_FLAGS,
                            attributes,
                            OpenOptions.Kind.ENTRY,
                            List.of()
                    )
            );
        });
    }
}