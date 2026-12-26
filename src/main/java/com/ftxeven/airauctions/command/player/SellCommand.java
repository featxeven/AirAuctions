package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.model.ListingDraft;
import org.bukkit.entity.Player;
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
    protected ListingDraft draft(Request<None> request) {
        return ListingDraft.auction(
                request.item(),
                request.slot(),
                request.amount(),
                request.price(),
                request.provider().id()
        );
    }
}