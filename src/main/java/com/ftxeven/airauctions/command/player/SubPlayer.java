package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.command.Scopes.Scope;
import com.ftxeven.airauctions.command.Scopes.ScopeAccess;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.gui.GuiIds;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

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
            if (scope instanceof Scope.Single target) {
                ViewSubcommand.openScope(guis, player, target, GuiIds.PLAYER_ACTIVE, GuiIds.TARGET_ACTIVE);
            }
        });
    }
}