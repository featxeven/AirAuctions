package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.command.Scopes.Scope;
import com.ftxeven.airauctions.command.Scopes.ScopeAccess;
import com.ftxeven.airauctions.core.command.CommandDispatch;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

public final class ViewSubcommand extends BaseCommand {

    private final String selfId;
    private final String targetId;
    private final ScopeAccess access;
    private final GuiManager guis;

    public ViewSubcommand(Context ctx,
                          String key,
                          String selfId,
                          String targetId,
                          GuiManager guis) {
        super(ctx, key);
        this.selfId = selfId;
        this.targetId = targetId;
        this.access = ScopeAccess.othersOnly(key);
        this.guis = guis;
    }

    @Override
    public boolean playerOnly() { return true; }

    @Override
    public int maxArgs(CommandSender sender) {
        return access.canTargetOthers(sender) ? 1 : 0;
    }

    @Override
    public String usage(CommandSender sender) {
        return CommandDispatch.usage(config(), access.canTargetOthers(sender));
    }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        Player player = (Player) sender;
        String typed = args.length > 0 ? args[0] : null;

        resolveScope(sender, typed, access, scope -> {
            if (scope instanceof Scope.Single target) {
                openScope(guis, player, target, selfId, targetId);
            }
        });
    }

    // player's own screen, or someone else's
    static void openScope(GuiManager guis,
                          Player viewer,
                          Scope.Single target,
                          String selfId,
                          String targetId) {
        if (target.self()) {
            guis.open(viewer, selfId, Map.of());
            return;
        }

        guis.open(
                viewer,
                targetId,
                Map.of("seller", target.name()),
                OpenOptions.entry(Map.of(GuiSession.ATTR_TARGET, target.uuid()), List.of()));
    }
}