package com.ftxeven.airauctions.service;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.service.confirmation.ConfirmationService;
import com.ftxeven.airauctions.service.discord.DiscordService;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.ExpiryTask;
import com.ftxeven.airauctions.service.listing.HistoryService;
import com.ftxeven.airauctions.service.listing.ListingMetadataService;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.listing.ListingValidator;
import com.ftxeven.airauctions.service.listing.match.ItemMatcher;
import com.ftxeven.airauctions.service.listing.workflow.AuctionService;
import com.ftxeven.airauctions.service.listing.workflow.BidService;
import com.ftxeven.airauctions.service.listing.workflow.CreationService;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import com.ftxeven.airauctions.service.player.NotificationService;
import com.ftxeven.airauctions.service.player.PlayerService;
import com.ftxeven.airauctions.service.simulation.SimulationService;
import org.bukkit.entity.Player;

// builds the services, and passes the server's lifecycle on to the ones that need it
public final class ServiceManager {

    private final Notices notices;
    private final EconomyService economy;
    private final PlayerService players;
    private final ListingMetadataService metadata;
    private final ListingService listings;
    private final HistoryService history;
    private final ListingValidator validator;
    private final AuctionService auctions;
    private final BidService bids;
    private final CreationService creation;
    private final ReclaimService reclaims;
    private final NotificationService notifications;
    private final ConfirmationService confirmations;
    private final ExpiryTask expiry;
    private final SimulationService simulation;

    public ServiceManager(AirAuctions plugin) {
        ConfigManager configs = plugin.configs();
        ItemMatcher matcher = new ItemMatcher(plugin.hooks());

        notices = new Notices(configs, plugin.messenger());
        economy = new EconomyService(plugin.economy(), configs);
        players = new PlayerService(plugin.cache(), plugin.database(), economy);
        metadata = new ListingMetadataService(configs, matcher);

        DiscordService discord = new DiscordService(
                configs, economy, players, plugin.messenger(), plugin.getLogger());

        listings = new ListingService(
                plugin.database(), plugin.cache(), configs, economy, metadata, players, notices, discord);
        history = new HistoryService(plugin.database(), plugin.cache(), configs);
        validator = new ListingValidator(configs, players, matcher, listings, economy);
        auctions = new AuctionService(configs, listings, history, economy, players, notices, discord);
        bids = new BidService(configs, listings, validator, history, economy, players, notices, discord);
        creation = new CreationService(configs, listings, validator, auctions, economy, players, notices, discord);
        reclaims = new ReclaimService(listings, notices);
        notifications = new NotificationService(configs, players, economy, listings, bids, plugin.messenger());
        confirmations = new ConfirmationService();
        expiry = new ExpiryTask(configs, listings, auctions, bids, plugin.getLogger());
        simulation = new SimulationService(
                configs, listings, history, economy, players, auctions, bids, creation);
    }

    // Lifecycle

    public void load() {
        expiry.start();
    }

    public void reload() {
        expiry.restart();
    }

    public void stop() {
        expiry.stop();
    }

    public void join(Player player) {
        players.join(player, () -> notifications.schedule(player));
    }

    public void quit(Player player) {
        confirmations.clear(player.getUniqueId());
    }

    public void resyncMetadataAsync(Runnable onComplete) {
        Scheduler.runAsync(() -> {
            listings.resyncMetadata(metadata);
            history.resyncMetadata(metadata);
            onComplete.run();
        });
    }

    // Accessors

    public Notices notices() {
        return notices;
    }

    public EconomyService economy() {
        return economy;
    }

    public PlayerService players() {
        return players;
    }

    public ListingService listings() {
        return listings;
    }

    public HistoryService history() {
        return history;
    }

    public ListingValidator validator() {
        return validator;
    }

    public AuctionService auctions() {
        return auctions;
    }

    public BidService bids() {
        return bids;
    }

    public CreationService creation() {
        return creation;
    }

    public ReclaimService reclaims() {
        return reclaims;
    }

    public ConfirmationService confirmations() {
        return confirmations;
    }

    public SimulationService simulation() {
        return simulation;
    }
}