package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.command.BaseCommand;
import com.ftxeven.airauctions.gui.GuiIds;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.util.ItemDisplay;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class DeleteCommand extends BaseCommand {

    public DeleteCommand(Context ctx) {
        super(ctx, "delete");
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.exactly(1);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        List<String> args = List.of(invocation.args());
        String id = invocation.args()[0];
        boolean confirmed = sender instanceof Player player && isConfirmation(player, args);

        // looked up even when confirmed: the listing may be gone by now
        Optional<Listing> listing = services().listings().find(id);

        if (listing.isEmpty()) {
            feedback().send(sender, "listings.delete.errors.not-found", Map.of("id", id));
        } else if (!confirmed && sender instanceof Player player && requiresConfirmation()) {
            askConfirmation(player, args, listing.get());
        } else {
            delete(sender, listing.get());
        }
    }

    // Confirmation

    private boolean requiresConfirmation() {
        return configs().main().listings().requireDeleteConfirmation();
    }

    private boolean isConfirmation(Player player,
                                   List<String> args) {
        Optional<Pending> pending = services().confirmations().confirm(player.getUniqueId(), key());
        return pending.isPresent() && pending.get().args().equals(args);
    }

    private void askConfirmation(Player player,
                                 List<String> args,
                                 Listing listing) {
        if (guiEnabled(GuiIds.DELETE)) {
            openGui(player, GuiIds.DELETE, Map.of(SessionKeys.LISTING_ID, listing.info().id()));
            return;
        }

        int timeout = configs().main().listings().deleteConfirmationTimeout();

        services().confirmations().request(
                player,
                key(),
                timeout,
                new Pending(args, listing),
                () -> feedback().send(player, "listings.delete.confirmation.expired", placeholders(listing))
        );

        Map<String, String> placeholders = placeholders(listing);
        placeholders.put("timeout", formatTimeout(timeout));
        feedback().send(player, "listings.delete.confirmation.request", placeholders);
    }

    // Deletion

    private void delete(CommandSender sender,
                        Listing listing) {
        switch (listing) {
            case Listing.Auction auction -> services().auctions().delete(auction, sender);
            case Listing.Bid bid -> services().bids().delete(bid, sender);
        }
    }

    private Map<String, String> placeholders(Listing listing) {
        Listing.Info info = listing.info();
        double price = switch (listing) {
            case Listing.Auction auction -> auction.price();
            case Listing.Bid bid -> bid.currentPrice();
        };

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("id", info.id());
        placeholders.put("seller", services().players().name(info.seller()));
        placeholders.put("amount", String.valueOf(info.amount()));
        ItemDisplay.formatInto(placeholders, "item", info.item(), configs().lang());
        services().economy().formatInto(placeholders, "price", info.economy(), price);

        return placeholders;
    }

    // Internal types

    private record Pending(List<String> args,
                           Listing listing) {}
}