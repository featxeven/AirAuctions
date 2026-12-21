package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.Feedback;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;
import com.ftxeven.airauctions.service.simulation.SimulationService;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.command.CommandSender;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class SimulateCommand implements CommandHandler {

    private static final List<String> TYPES = Arrays.stream(SimulationService.Mix.values())
            .map(mix -> mix.name().toLowerCase(Locale.ROOT))
            .toList();

    private static final String USAGE = "/%label% %sublabel% <generate|clear|status>";
    private static final String GENERATE_USAGE =
            "/%label% %sublabel% generate <amount> [" + String.join("|", TYPES) + "] [players=N] [seed=N]";

    private static final int CONFIRM_THRESHOLD = 500;
    private static final long CONFIRM_TIMEOUT_MS = 30_000;
    private static final long PROGRESS_INTERVAL_MS = 2_000;

    private final AirAuctions plugin;
    private final Feedback feedback;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean busy = new AtomicBoolean();

    public SimulateCommand(AirAuctions plugin,
                           Feedback feedback) {
        this.plugin = plugin;
        this.feedback = feedback;
    }

    // CommandHandler

    @Override
    public String name() {
        return "simulate";
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.ANY;
    }

    @Override
    public String usage(CommandSender sender) {
        return USAGE;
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
            default -> feedback.incorrectUsage(sender, invocation.format(USAGE));
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        return TabSources.matching(candidates(sender, args), args[args.length - 1]);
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

    // generate <amount> [type] [players=N] [seed=N]
    private static Optional<SimulationService.GenerateOptions> parse(String[] args) {
        if (args.length < 2) {
            return Optional.empty();
        }

        try {
            int count = Integer.parseInt(args[1]);
            SimulationService.Mix mix = SimulationService.Mix.MIXED;
            long seed = System.nanoTime();
            int players = -1; // picked from the amount

            for (int i = 2; i < args.length; i++) {
                String arg = args[i].toLowerCase(Locale.ROOT);

                if (arg.startsWith("players=")) {
                    players = Integer.parseInt(arg.substring("players=".length()));

                    if (players < 2) {
                        return Optional.empty(); // a sale needs a seller and a buyer
                    }
                } else if (arg.startsWith("seed=")) {
                    seed = Long.parseLong(arg.substring("seed=".length()));
                } else {
                    mix = SimulationService.Mix.valueOf(arg.toUpperCase(Locale.ROOT));
                }
            }

            return Optional.of(new SimulationService.GenerateOptions(count, mix, seed, players));
        } catch (IllegalArgumentException e) { // also covers bad numbers
            return Optional.empty();
        }
    }

    // Tab completion

    private List<String> candidates(CommandSender sender,
                                    String[] args) {
        if (args.length == 1) {
            return pending.containsKey(sender.getName())
                    ? List.of("confirm", "generate", "clear", "status")
                    : List.of("generate", "clear", "status");
        }

        if (!args[0].equalsIgnoreCase("generate")) {
            return List.of();
        }

        if (args.length == 2) {
            return List.of("100", "500", "1000", "5000");
        }

        List<String> used = Arrays.stream(args, 2, args.length - 1)
                .map(arg -> arg.toLowerCase(Locale.ROOT))
                .toList();
        List<String> options = new ArrayList<>();

        if (used.stream().noneMatch(TYPES::contains)) {
            options.addAll(TYPES);
        }

        for (String flag : List.of("players=", "seed=")) {
            if (used.stream().noneMatch(arg -> arg.startsWith(flag))) {
                options.add(flag);
            }
        }

        return options;
    }

    // Internal types

    private record Pending(SimulationService.GenerateOptions options,
                           long expiresAt) {}
}