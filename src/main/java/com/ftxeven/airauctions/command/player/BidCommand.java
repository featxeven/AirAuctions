package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.service.listing.ListingValidator;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

public final class BidCommand extends CreateListingCommand<Integer> {

    public BidCommand(Context ctx) {
        super(ctx, "bid", "bids.create");
    }

    @Override
    protected MainConfig.ListingFlow flow() {
        return configs().main().bids().flow();
    }

    @Override
    protected boolean takesExtra() {
        return true;
    }

    @Override
    protected Optional<Integer> parseExtra(Player seller,
                                           @Nullable String token) {
        ListingValidator validator = services().validator();

        if (token == null) {
            return Optional.of(validator.durationBounds(seller).clamp(configs().main().bids().defaultDuration()));
        }

        OptionalInt parsed = durations().parseSeconds(token, spec().sourceParam(2, "DURATION_UNITS"));
        Integer seconds = parsed.isPresent() ? parsed.getAsInt() : null;

        return services().notices().report(seller, validator.checkDuration(seller, seconds))
                ? Optional.empty()
                : Optional.of(seconds);
    }

    @Override
    protected Map<String, String> previewPlaceholders(Player seller,
                                                      Integer seconds) {
        return Map.of("duration", formatSeconds(seconds));
    }

    @Override
    protected ListingDraft draft(Request<Integer> request) {
        return ListingDraft.bid(
                request.item(),
                request.slot(),
                request.amount(),
                request.extra(),
                request.price(),
                request.provider().id()
        );
    }
}