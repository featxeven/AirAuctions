package com.ftxeven.airauctions.service.discord;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.ExpansionsConfig;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.util.ItemDisplay;
import com.ftxeven.airauctions.util.TimeFormatter;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

public final class DiscordService {

    private final ConfigManager configs;
    private final EconomyService economy;
    private final PlayerService players;
    private final EmbedRenderer renderer;
    private final WebhookDispatcher dispatcher;
    private final Logger logger;

    public DiscordService(ConfigManager configs,
                          EconomyService economy,
                          PlayerService players,
                          Messenger messenger,
                          Logger logger) {
        this.configs = configs;
        this.economy = economy;
        this.players = players;
        this.renderer = new EmbedRenderer(messenger);
        this.dispatcher = new WebhookDispatcher(logger);
        this.logger = logger;
    }

    // every embed gets %id%, %item%, %amount%, %economy% and %player% (the seller). 'extra' adds to and overrides them
    public void post(Event type,
                     Listing.Info info,
                     Map<String, String> extra) {
        ExpansionsConfig.Discord discord = configs.expansions().discord();
        ExpansionsConfig.DiscordEvent event = type.config.apply(discord.events());

        if (!discord.enabled() || !event.enabled()) {
            return;
        }

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("id", info.id());
        placeholders.put("item", ItemDisplay.name(info.item(), configs.lang()));
        placeholders.put("amount", String.valueOf(info.amount()));
        placeholders.put("economy", economy.displayName(info.economy()));
        placeholders.put("player", players.name(info.seller()));
        placeholders.putAll(extra);

        if (type.expiryKey != null) {
            ExpansionsConfig.TimeFormat format = event.timeFormat() != null
                    ? event.timeFormat()
                    : discord.timeFormat();

            placeholders.put(type.expiryKey,
                    TimeFormatter.discordTimestamp(info.expiresAt(), format, extra.get(type.expiryKey)));
        }

        try {
            String url = event.webhookUrl().isBlank() ? discord.webhookUrl() : event.webhookUrl();
            dispatcher.send(url, renderer.payload(event, placeholders));
        } catch (Exception e) {
            logger.warning("Could not build Discord embed, skipping: " + e.getMessage());
        }
    }

    public enum Event {
        AUCTION_NEW(ExpansionsConfig.Events::auctionNew, "expires"),
        AUCTION_SOLD(ExpansionsConfig.Events::auctionSold, null),
        AUCTION_PARTIAL_SOLD(ExpansionsConfig.Events::auctionPartialSold, null),
        AUCTION_EXPIRED(ExpansionsConfig.Events::auctionExpired, null),
        BID_NEW(ExpansionsConfig.Events::bidNew, "duration"),
        BID_PLACED(ExpansionsConfig.Events::bidPlaced, null),
        BID_ENDED(ExpansionsConfig.Events::bidEnded, null),
        BID_EXPIRED(ExpansionsConfig.Events::bidExpired, null),
        LISTING_DELETED(ExpansionsConfig.Events::listingDeleted, null);

        private final Function<ExpansionsConfig.Events, ExpansionsConfig.DiscordEvent> config;
        private final @Nullable String expiryKey; // the placeholder shown as a Discord timestamp

        Event(Function<ExpansionsConfig.Events, ExpansionsConfig.DiscordEvent> config,
              @Nullable String expiryKey) {
            this.config = config;
            this.expiryKey = expiryKey;
        }
    }
}