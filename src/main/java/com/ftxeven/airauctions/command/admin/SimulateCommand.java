package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.argument.FlagTokens;
import com.ftxeven.airauctions.service.simulation.SimulationService;
import com.ftxeven.airauctions.core.util.Scheduler;
import org.bukkit.command.CommandSender;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.logging.Level;

final class SimulateCommand extends Subcommand {

    private static final List<String> TYPES = Arrays.stream(SimulationService.Mix.values())
            .map(mix -> mix.name().toLowerCase(Locale.ROOT))
            .toList();

    private static final FlagTokens.Flag<SimulationService.Mix> TYPE = new FlagTokens.Flag<>(
            "type",
            () -> TYPES,
            value -> Arrays.stream(SimulationService.Mix.values())
                    .filter(mix -> mix.name().equalsIgnoreCase(value))
                    .findFirst()
                    .orElse(null));

    private static final FlagTokens.Flag<Integer> PLAYERS = new FlagTokens.Flag<>("players", List::of, value -> {
        Integer players = parseNumber(value, Integer::valueOf);
        return players != null && players >= 2 ? players : null; // a sale needs a seller and a buyer
    });

    private static final FlagTokens.Flag<Long> SEED =
            new FlagTokens.Flag<>("seed", List::of, value -> parseNumber(value, Long::valueOf));

    private static final List<FlagTokens.Flag<?>> FLAGS = List.of(TYPE, PLAYERS, SEED);

    private static final String GENERATE_USAGE =
            "/%label% %sublabel% generate <amount> [-type:" + String.join("|", TYPES) + "] [-players:N] [-seed:N]";

    private static final int CONFIRM_THRESHOLD = 500;
    private static final long CONFIRM_TIMEOUT_MS = 30_000;
    private static final long PROGRESS_INTERVAL_MS = 2_000;

    private final AirAuctions plugin;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean busy = new AtomicBoolean();

    SimulateCommand(AirAuctions plugin,
                    Feedback feedback) {
        super(feedback, "simulate", "<generate|clear|status>", Arity.ANY);
        this.plugin = plugin;
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String action = invocation.args().length == 0 ? "status" : invocation.args()[0].toLowerCase(Locale.ROOT);

        switch (action) {
            case "generate" -> generate(invocation);
            case "confirm" -> confirm(sender);
            case "clear" -> clear(sender);
            case "status" -> status(sender);
            default -> sendUsage(invocation);
        }
    }

    // Actions

    private void generate(Invocation invocation) {
        CommandSender sender = invocation.sender();
        Optional<SimulationService.GenerateOptions> parsed = parse(invocation.args());

        if (parsed.isEmpty()) {
            feedback.incorrectUsage(sender, invocation.format(GENERATE_USAGE));
            return;
        }

        SimulationService.GenerateOptions options = parsed.get();

        if (options.count() <= 0) {
            reply(sender, "invalid-count", Map.of());
            return;
        }

        pending.remove(sender.getName()); // a newer request replaces a waiting one

        if (options.count() <= CONFIRM_THRESHOLD) {
            start(sender, options);
            return;
        }

        pending.put(sender.getName(), new Pending(options, System.currentTimeMillis() + CONFIRM_TIMEOUT_MS));
        reply(sender, "confirm-required", Map.of("count", String.valueOf(options.count())));
    }

    private void confirm(CommandSender sender) {
        Pending request = pending.remove(sender.getName());

        if (request == null || System.currentTimeMillis() > request.expiresAt()) {
            reply(sender, "nothing-to-confirm", Map.of());
        } else {
            start(sender, request.options());
        }
    }

    private void start(CommandSender sender,
                       SimulationService.GenerateOptions options) {
        exclusive(sender, "generate", () -> {
            reply(sender, "started", Map.of("count", String.valueOf(options.count())));

            long[] lastReport = {System.currentTimeMillis()};

            SimulationService.Result result = plugin.services().simulation().generate(options, (completed, total) -> {
                long now = System.currentTimeMillis();

                if (completed == total || now - lastReport[0] < PROGRESS_INTERVAL_MS) {
                    return; // the result message covers 100%
                }

                lastReport[0] = now;
                reply(sender, "progress", Map.of(
                        "percent", String.valueOf(completed * 100L / total),
                        "count", String.valueOf(completed),
                        "total", String.valueOf(total)
                ));
            });

            reply(sender, "result", Map.of(
                    "auctions", String.valueOf(result.auctionsCreated()),
                    "bids", String.valueOf(result.bidsCreated()),
                    "purchases", String.valueOf(result.purchasesSimulated()),
                    "players", String.valueOf(result.playersUsed()),
                    "seed", String.valueOf(result.seed())
            ));
        });
    }

    private void clear(CommandSender sender) {
        exclusive(sender, "clear", () -> {
            int removed = plugin.services().simulation().clear();
            reply(sender, "cleared", Map.of("count", String.valueOf(removed)));
        });
    }

    private void status(CommandSender sender) {
        guarded(sender, "status", () -> {
            SimulationService.Status status = plugin.services().simulation().status();

            reply(sender, "status", Map.of(
                    "listings", String.valueOf(status.trackedListings()),
                    "players", String.valueOf(status.syntheticPlayers()),
                    "providers", String.valueOf(status.usableProviders())
            ));
        });
    }

    // Execution

    // one generate or clear at a time, so a clear can't run underneath a generate
    private void exclusive(CommandSender sender,
                           String action,
                           Runnable task) {
        if (!busy.compareAndSet(false, true)) {
            reply(sender, "busy", Map.of());
            return;
        }

        guarded(sender, action, () -> {
            try {
                task.run();
            } finally {
                busy.set(false);
            }
        });
    }

    private void guarded(CommandSender sender,
                         String action,
                         Runnable task) {
        Scheduler.runAsync(() -> {
            try {
                task.run();
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Simulation '" + action + "' failed", e);
                reply(sender, "failed", Map.of());
            }
        });
    }

    private void reply(CommandSender sender,
                       String key,
                       Map<String, String> placeholders) {
        Scheduler.runTargetAware(sender, () -> feedback.send(sender, "general.simulate." + key, placeholders));
    }

    // Parsing

    // generate <amount> [-type:x] [-players:N] [-seed:N]
    private static Optional<SimulationService.GenerateOptions> parse(String[] args) {
        if (args.length < 2) {
            return Optional.empty();
        }

        Integer count = parseNumber(args[1], Integer::valueOf);

        if (count == null || !(FlagTokens.parse(args, 2, FLAGS) instanceof FlagTokens.Result.Parsed(var flags))) {
            return Optional.empty();
        }

        SimulationService.Mix mix = flags.get(TYPE);
        Long seed = flags.get(SEED);
        Integer players = flags.get(PLAYERS);

        return Optional.of(new SimulationService.GenerateOptions(
                count,
                mix != null ? mix : SimulationService.Mix.MIXED,
                seed != null ? seed : System.nanoTime(),
                players != null ? players : -1)); // -1 is picked from the amount
    }

    // null when it isn't a number
    private static <T> T parseNumber(String value,
                                     Function<String, T> parser) {
        try {
            return parser.apply(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // Tab completion

    @Override
    protected Collection<String> suggestions(CommandSender sender,
                                             String[] args) {
        if (args.length == 1) {
            return pending.containsKey(sender.getName())
                    ? List.of("confirm", "generate", "clear", "status")
                    : List.of("generate", "clear", "status");
        }

        if (!args[0].equalsIgnoreCase("generate")) {
            return List.of();
        }

        return args.length == 2
                ? List.of("100", "500", "1000", "5000")
                : FlagTokens.suggest(args, 2, FLAGS);
    }

    // Internal types

    private record Pending(SimulationService.GenerateOptions options,
                           long expiresAt) {}
}