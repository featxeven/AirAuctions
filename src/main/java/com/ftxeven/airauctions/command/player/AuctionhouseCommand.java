package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.command.CommandDispatcher;
import com.ftxeven.airauctions.core.command.CommandRegistry;
import com.ftxeven.airauctions.core.command.DurationUnits;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.gui.GuiIds;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

public final class AuctionhouseCommand extends BaseCommand {

    private final CommandDispatcher dispatcher;
    private final GuiManager guis;
    private final CommandRegistry subcommands;

    public AuctionhouseCommand(Context ctx,
                               CommandDispatcher dispatcher,
                               DurationUnits durationUnits,
                               GuiManager guis) {
        super(ctx, "auctionhouse");
        this.dispatcher = dispatcher;
        this.guis = guis;

        this.subcommands = new CommandRegistry()
                .register(new SubSlots(ctx))
                .register(new SubSell(ctx, guis))
                .register(new SubBid(ctx, durationUnits, guis))
                .register(new SubDelete(ctx, guis))
                .register(new ViewSubcommand(ctx, "listings", GuiIds.PLAYER_ACTIVE, GuiIds.TARGET_ACTIVE, guis))
                .register(new ViewSubcommand(ctx, "expired", GuiIds.PLAYER_EXPIRED, GuiIds.TARGET_EXPIRED, guis))
                .register(new ViewSubcommand(ctx, "storage", GuiIds.PLAYER_STORAGE, GuiIds.TARGET_STORAGE, guis))
                .register(new ViewSubcommand(ctx, "history", GuiIds.PLAYER_HISTORY, GuiIds.TARGET_HISTORY, guis))
                .register(new SubSearch(ctx, guis))
                .register(new SubPlayer(ctx, guis));
    }

    // Open to everyone, each subcommand checks its own permission

    @Override
    public String permission() {
        return null;
    }

    // Argument counts are validated per subcommand

    @Override
    public int maxArgs() {
        return -1;
    }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        dispatcher.dispatch(
                subcommands,
                sender,
                label,
                args,
                isShortcut(label),
                () -> onNoMatch(sender, label, args)
        );
    }

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        return dispatcher.tabComplete(subcommands, sender, args);
    }

    private void onNoMatch(CommandSender sender,
                           String label,
                           String[] args) {
        if (args.length > 0) {
            sendUsageError(sender, label, null);
            return;
        }

        if (sender instanceof Player player) {
            openGui(player);
        } else {
            messenger().send(sender, configs().lang().get("errors.access.player-only"));
        }
    }

    private void openGui(Player player) {
        boolean categoriesEnabled = guis.definition(GuiIds.CATEGORIES)
                .map(definition -> definition.settings().enabled())
                .orElse(false);

        guis.open(player, categoriesEnabled ? GuiIds.CATEGORIES : GuiIds.MARKET, Map.of());
    }

    // True when invoked through a shortcut (e.g. /auction) instead of the command's own name or aliases

    private boolean isShortcut(String label) {
        return !name().equalsIgnoreCase(label)
                && aliases().stream().noneMatch(label::equalsIgnoreCase);
    }
}