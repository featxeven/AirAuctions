package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.gui.ListingDraft;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.listing.ListingValidator;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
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

        return services().notices().report(seller, validator.validateDuration(seller, seconds))
                ? Optional.empty()
                : Optional.of(seconds);
    }

    @Override
    protected Integer bidDuration(Integer seconds) {
        return seconds;
    }

    @Override
    protected Map<String, String> previewPlaceholders(Player seller,
                                                      Integer seconds) {
        return Map.of("duration", formatSeconds(seconds));
    }

    @Override
    protected Optional<ListingService.Prepared> prepare(Player seller,
                                                        ItemStack item,
                                                        Request<Integer> request) {
        return services().bids().prepare(
                seller,
                item,
                request.amount(),
                request.price(),
                request.extra(),
                request.provider()
        );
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

    @Override
    protected void announce(Player seller,
                            ListingService.Prepared prepared) {
        services().bids().announceCreated(seller, prepared);
    }
}