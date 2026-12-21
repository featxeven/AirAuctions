package com.ftxeven.airauctions.command.player;

import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.core.command.CommandDispatch;
import com.ftxeven.airauctions.core.command.DurationUnits;
import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.gui.ListingDraft;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.listing.ListingValidator;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

public final class SubBid extends DraftSubcommand<Integer> {

    private final DurationUnits durationUnits;

    public SubBid(Context ctx,
                  DurationUnits durationUnits,
                  GuiManager guis) {
        super(ctx, "bid", 1, "bids.create", guis);
        this.durationUnits = durationUnits;
    }

    @Override
    protected MainConfig.ListingFlow flow() {
        return configs().main().bids().flow();
    }

    @Override
    protected CommandDispatch.Availability extraAvailability() {
        return CommandDispatch.Availability.OPTIONAL;
    }

    @Override
    protected @Nullable Integer bidDuration(Integer durationSeconds) {
        return durationSeconds;
    }

    @Override
    protected Optional<Integer> parseLeadingExtra(Player seller, Optional<String> token) {
        ListingValidator validator = services().validator();

        if (token.isEmpty()) {
            return Optional.of(validator.durationBounds(seller).clamp(configs().main().bids().defaultDuration()));
        }

        Integer seconds = parseSeconds(token.get());

        return services().notices().report(seller, validator.validateDuration(seller, seconds))
                ? Optional.empty()
                : Optional.of(seconds);
    }

    @Override
    protected Map<String, String> previewPlaceholders(Player seller,
                                                      Integer durationSeconds) {
        return Map.of(
                "duration",
                TimeFormatter.duration(
                        Duration.ofSeconds(durationSeconds),
                        configs().main().formatting(),
                        configs().lang()
                )
        );
    }

    @Override
    protected Optional<ListingService.Prepared> prepareListing(Player seller,
                                                               ItemStack item,
                                                               int amount,
                                                               double price,
                                                               EconomyProvider provider,
                                                               Integer durationSeconds) {
        return services().bids().prepare(
                seller,
                item,
                amount,
                price,
                durationSeconds,
                provider
        );
    }

    @Override
    protected ListingDraft buildDraft(ItemStack itemSnapshot,
                                      int slot,
                                      int amount,
                                      double price,
                                      EconomyProvider provider,
                                      Integer durationSeconds) {
        return ListingDraft.bid(
                itemSnapshot,
                slot,
                amount,
                durationSeconds,
                price,
                provider.id()
        );
    }

    @Override
    protected void announceCreated(Player seller,
                                   ListingService.Prepared prepared) {
        services().bids().announceCreated(seller, prepared);
    }

    // A bare "300" or a chain of unit segments like "2h45m"

    private Integer parseSeconds(String raw) {
        OptionalLong parsedTicks = durationUnits.parse(raw, durationFilter());
        if (parsedTicks.isEmpty()) {
            return null;
        }

        OptionalInt seconds = DurationUnits.wholeSeconds(parsedTicks.getAsLong());
        return seconds.isPresent() ? seconds.getAsInt() : null;
    }

    private String durationFilter() {
        return DurationUnits.filterFor(config().tabComplete(), 2);
    }
}