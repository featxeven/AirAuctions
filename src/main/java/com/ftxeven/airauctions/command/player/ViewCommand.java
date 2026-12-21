package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.core.command.argument.Targets.Access;
import com.ftxeven.airauctions.core.command.argument.Targets.Target;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.permission.Permissions;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;

// a player's own screen or someone else's: "/ah listings [player]" and "/ah player <player>"
public final class ViewCommand extends BaseCommand {

    private final String selfGui;
    private final String targetGui;
    private final Access access;
    private final boolean targetRequired;

    private ViewCommand(Context ctx,
                        String key,
                        String selfGui,
                        String targetGui,
                        Access access,
                        boolean targetRequired) {
        super(ctx, key);
        this.selfGui = selfGui;
        this.targetGui = targetGui;
        this.access = access;
        this.targetRequired = targetRequired;
    }

    public static ViewCommand own(Context ctx,
                                  String key,
                                  String selfGui,
                                  String targetGui) {
        Access access = Access.otherPlayers(Permissions.commandOthers(key));
        return new ViewCommand(ctx, key, selfGui, targetGui, access, false);
    }

    public static ViewCommand player(Context ctx,
                                     String selfGui,
                                     String targetGui) {
        return new ViewCommand(ctx, "player", selfGui, targetGui, Access.ANY_PLAYER, true);
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender) {
        if (targetRequired) {
            return Arity.exactly(1);
        }

        return access.canTargetOthers(sender) ? Arity.between(0, 1) : Arity.NONE;
    }

    @Override
    public String usage(CommandSender sender) {
        return spec().usage(!targetRequired && access.canTargetOthers(sender));
    }

    @Override
    public void execute(Invocation invocation) {
        Player viewer = invocation.player();

        targets().resolve(viewer, invocation.arg(0), access, target -> {
            if (target instanceof Target.Single single) {
                open(viewer, single);
            }
        });
    }

    private void open(Player viewer,
                      Target.Single target) {
        if (target.self()) {
            openGui(viewer, selfGui, Map.of());
            return;
        }

        openGui(
                viewer,
                targetGui,
                Map.of("seller", target.name()),
                Map.of(GuiSession.ATTR_TARGET, target.uuid())
        );
    }
}