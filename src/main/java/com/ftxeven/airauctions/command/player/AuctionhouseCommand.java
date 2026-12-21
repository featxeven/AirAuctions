package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.gui.GuiIds;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

public final class AuctionhouseCommand extends BaseCommand {

    private final List<CommandHandler> children;

    public AuctionhouseCommand(Context ctx,
                               List<CommandHandler> children) {
        super(ctx, "auctionhouse");
        this.children = children;
    }

    // open to everyone: each subcommand checks its own permission
    @Override
    public @Nullable String permission() {
        return null;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.ANY;
    }

    @Override
    public List<CommandHandler> children() {
        return children;
    }

    // only reached when no subcommand matched
    @Override
    public void execute(Invocation invocation) {
        if (invocation.args().length > 0) {
            sendUsage(invocation);
        } else if (invocation.sender() instanceof Player player) {
            openMenu(player);
        } else {
            feedback().playerOnly(invocation.sender());
        }
    }

    private void openMenu(Player player) {
        openGui(player, guiEnabled(GuiIds.CATEGORIES) ? GuiIds.CATEGORIES : GuiIds.MARKET, Map.of());
    }
}