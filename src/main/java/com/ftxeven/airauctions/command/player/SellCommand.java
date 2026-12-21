package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.gui.ListingDraft;
import com.ftxeven.airauctions.service.listing.ListingService;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;

public final class SellCommand extends CreateListingCommand<CreateListingCommand.None> {

    public SellCommand(Context ctx) {
        super(ctx, "sell", "auctions.sell");
    }

    @Override
    protected MainConfig.ListingFlow flow() {
        return configs().main().auctions().flow();
    }

    @Override
    protected Optional<None> parseExtra(Player seller,
                                        @Nullable String token) {
        return Optional.of(new None());
    }

    @Override
    protected Map<String, String> previewPlaceholders(Player seller,
                                                      None extra) {
        return Map.of("expires", services().auctions().previewExpires(seller));
    }

    @Override
    protected Optional<ListingService.Prepared> prepare(Player seller,
                                                        ItemStack item,
                                                        Request<None> request) {
        return services().auctions().prepare(
                seller,
                item,
                request.amount(),
                request.price(),
                request.provider()
        );
    }

    @Override
    protected ListingDraft draft(Request<None> request) {
        return ListingDraft.auction(
                request.item(),
                request.slot(),
                request.amount(),
                request.price(),
                request.provider().id()
        );
    }

    @Override
    protected void announce(Player seller,
                            ListingService.Prepared prepared) {
        services().auctions().announceCreated(seller, prepared);
    }
}