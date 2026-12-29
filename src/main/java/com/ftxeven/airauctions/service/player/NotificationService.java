package com.ftxeven.airauctions.service.player;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.config.MainConfig;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Messenger.Message;
import com.ftxeven.airauctions.core.message.Placeholders;
import com.ftxeven.airauctions.core.util.Scheduler;
import com.ftxeven.airauctions.database.query.ListingQuery;
import com.ftxeven.airauctions.model.Listing;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.economy.EconomyService;
import com.ftxeven.airauctions.service.listing.ListingService;
import com.ftxeven.airauctions.service.listing.workflow.BidService;
import com.ftxeven.airauctions.util.ItemDisplay;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

// what happens on joining: money kept for a player is paid, and they're told about it and about bids they won
public final class NotificationService {

    // a kind of money owed, and how the join message writes it
    private record Section(PlayerService.Owed owed,
                           String langPrefix,
                           String single,
                           String multiple) {}

    private static final List<Section> SECTIONS = List.of(
            new Section(PlayerService.Owed.EARNINGS, "notifications.earnings", "earned", "earnings"),
            new Section(PlayerService.Owed.REFUNDS, "notifications.refunds", "refund", "refunds"));

    private final ConfigManager configs;
    private final PlayerService players;
    private final EconomyService economy;
    private final ListingService listings;
    private final BidService bids;
    private final Messenger messenger;

    public NotificationService(ConfigManager configs,
                               PlayerService players,
                               EconomyService economy,
                               ListingService listings,
                               BidService bids,
                               Messenger messenger) {
        this.configs = configs;
        this.players = players;
        this.economy = economy;
        this.listings = listings;
        this.bids = bids;
        this.messenger = messenger;
    }

    public void schedule(Player player) {
        int delay = Math.max(1, configs.main().notifications().joinDelay());
        Scheduler.runEntityLater(player, () -> collect(player), delay);
    }

    // takes what is waiting off the books, then pays it on the player's own thread
    private void collect(Player player) {
        UUID uuid = player.getUniqueId();

        Scheduler.runAsync(() -> {
            Map<Section, Map<String, Double>> owed = new LinkedHashMap<>();

            for (Section section : SECTIONS) {
                Map<String, Double> amounts = players.takePending(uuid, section.owed());

                if (!amounts.isEmpty()) {
                    owed.put(section, amounts);
                }
            }

            // if they've left meanwhile, paying keeps the money for next time
            Scheduler.runEntity(player, () -> settle(player, owed), () -> pay(uuid, owed));
        });
    }

    // the money is always paid, whether or not the player is told about it
    private void settle(Player player,
                        Map<Section, Map<String, Double>> owed) {
        pay(player.getUniqueId(), owed);

        MainConfig.Notifications config = configs.main().notifications();

        if (config.enabled() && config.joinDelay() >= 0) {
            tell(player, owed);
        }
    }

    private void pay(UUID uuid,
                     Map<Section, Map<String, Double>> owed) {
        owed.forEach((section, amounts) -> players.pay(uuid, section.owed(), amounts));
    }

    private void tell(Player player,
                      Map<Section, Map<String, Double>> owed) {
        List<Listing.Bid> won = dueForReminder(player.getUniqueId());

        if (owed.isEmpty() && won.isEmpty()) {
            return;
        }

        List<String> lines = new ArrayList<>(configs.lang().get("notifications.header"));
        Map<String, String> placeholders = new HashMap<>();

        owed.forEach((section, amounts) -> appendOwed(section, amounts, lines, placeholders));

        if (!won.isEmpty()) {
            appendWon(won, lines, placeholders);
            won.forEach(bid -> listings.markBidReminderShown(bid.info().id()));
        }

        messenger.send(player, Message.of(lines, placeholders));
    }

    // Money owed

    private void appendOwed(Section section,
                            Map<String, Double> amounts,
                            List<String> lines,
                            Map<String, String> placeholders) {
        if (amounts.size() == 1) {
            Map.Entry<String, Double> only = amounts.entrySet().iterator().next();
            lines.addAll(configs.lang().get(section.langPrefix() + ".single"));
            economy.formatInto(placeholders, section.single(), only.getKey(), only.getValue());
            return;
        }

        String template = configs.lang().get(section.langPrefix() + ".entry").getFirst();
        String separator = configs.lang().get(section.langPrefix() + ".separator").getFirst();

        lines.addAll(configs.lang().get(section.langPrefix() + ".multiple"));
        placeholders.put(section.multiple(), amounts.entrySet().stream()
                .map(entry -> {
                    Map<String, String> values = new HashMap<>();
                    economy.formatInto(values, "amount", entry.getKey(), entry.getValue());
                    values.put("economy", economy.displayName(entry.getKey()));
                    return Placeholders.apply(null, template, values);
                })
                .collect(Collectors.joining(separator)));
    }

    // Won bids

    private List<Listing.Bid> dueForReminder(UUID uuid) {
        int repeatTimes = configs.main().notifications().repeatTimes();

        return listings.findAll(ListingQuery.owned(uuid, ListingScope.STORAGE)).stream()
                .filter(Listing.Bid.class::isInstance)
                .map(Listing.Bid.class::cast)
                .filter(bid -> repeatTimes < 0 || bid.remindersShown() < repeatTimes)
                .toList();
    }

    private void appendWon(List<Listing.Bid> won,
                           List<String> lines,
                           Map<String, String> placeholders) {
        if (won.size() == 1) {
            Listing.Bid bid = won.getFirst();
            lines.addAll(configs.lang().get("notifications.won-bids.single"));
            placeholders.putAll(wonPlaceholders(bid));
            placeholders.put("purges", bids.purgesPlaceholder(bid.info().endedAt()));
            return;
        }

        String template = configs.lang().get("notifications.won-bids.entry").getFirst();
        String separator = configs.lang().get("notifications.won-bids.separator").getFirst();
        Instant soonest = won.stream()
                .map(bid -> bid.info().endedAt())
                .min(Instant::compareTo)
                .orElseThrow();

        lines.addAll(configs.lang().get("notifications.won-bids.multiple"));
        placeholders.put("total", String.valueOf(won.size()));
        placeholders.put("bids", won.stream()
                .map(bid -> Placeholders.apply(null, template, wonPlaceholders(bid)))
                .collect(Collectors.joining(separator)));
        placeholders.put("purges", bids.purgesPlaceholder(soonest));
    }

    private Map<String, String> wonPlaceholders(Listing.Bid bid) {
        Listing.Info info = bid.info();
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("amount", String.valueOf(info.amount()));
        placeholders.put("item", ItemDisplay.name(info.item(), configs.lang()));
        placeholders.put("seller", players.name(info.seller()));
        placeholders.put("total_bidders", String.valueOf(bid.totalBidders()));
        economy.formatInto(placeholders, "price", info.economy(), bid.startingPrice());
        economy.formatInto(placeholders, "offer", info.economy(), bid.currentPrice());
        return placeholders;
    }
}