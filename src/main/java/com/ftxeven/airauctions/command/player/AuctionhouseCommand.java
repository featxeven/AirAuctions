package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.command.CommandDispatcher;
import com.ftxeven.airauctions.core.command.CommandRegistry;
import com.ftxeven.airauctions.core.command.DurationUnits;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.gui.impl.ActiveGui;
import com.ftxeven.airauctions.gui.impl.ExpiredGui;
import com.ftxeven.airauctions.gui.impl.HistoryGui;
import com.ftxeven.airauctions.gui.impl.StorageGui;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;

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
                .register(new SubOpen(ctx, guis))
                .register(new ViewSubcommand(ctx, "listings", ActiveGui.SELF_ID, ActiveGui.TARGET_ID, guis))
                .register(new ViewSubcommand(ctx, "expired", ExpiredGui.SELF_ID, ExpiredGui.TARGET_ID, guis))
                .register(new ViewSubcommand(ctx, "storage", StorageGui.SELF_ID, StorageGui.TARGET_ID, guis))
                .register(new ViewSubcommand(ctx, "history", HistoryGui.SELF_ID, HistoryGui.TARGET_ID, guis))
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
        boolean categoriesEnabled = guis.definition("browsing/categories")
                .map(definition -> definition.settings().enabled())
                .orElse(false);

        guis.open(
                player,
                categoriesEnabled ? "browsing/categories" : "browsing/global",
                new HashMap<>()
        );
    }

    // True when invoked through a shortcut (e.g. /auction) instead of the command's own name or aliases

    private boolean isShortcut(String label) {
        return !name().equalsIgnoreCase(label)
                && aliases().stream().noneMatch(label::equalsIgnoreCase);
    }
}