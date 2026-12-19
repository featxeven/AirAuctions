package com.ftxeven.airauctions.command.admin;

import com.ftxeven.airauctions.AirAuctions;
import com.ftxeven.airauctions.command.CommandDispatcher;
import com.ftxeven.airauctions.core.command.CommandHandler;
import com.ftxeven.airauctions.permission.Permissions;
import com.ftxeven.airauctions.service.simulation.SimulationService;
import com.ftxeven.airauctions.util.Scheduler;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class SubSimulate implements CommandHandler {

    private static final String USAGE = "/airauctions simulate <generate|clear|status>";
    private static final String GENERATE_USAGE =
            "/airauctions simulate generate <amount> [mixed|auctions|bids] [players=N] [seed=N]";
    private static final List<String> TYPES = List.of("mixed", "auctions", "bids");

    private static final int CONFIRM_THRESHOLD = 500;
    private static final long CONFIRM_TIMEOUT_MS = 30_000;
    private static final long PROGRESS_INTERVAL_MS = 2_000;

    private final AirAuctions plugin;

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean busy = new AtomicBoolean();

    public SubSimulate(AirAuctions plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "simulate";
    }

    @Override
    public String permission() {
        return Permissions.ADMIN;
    }

    @Override
    public int maxArgs() {
        return -1;
    }

    @Override
    public String usage() {
        return USAGE;
    }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        String action = args.length == 0
                ? "status"
                : args[0].toLowerCase(Locale.ROOT);

        switch (action) {
            case "generate" -> generate(sender, args);
            case "confirm" -> confirm(sender);
            case "clear" -> clear(sender);
            case "status" -> status(sender);
            default -> sendUsage(sender, USAGE);
        }
    }

    // Actions

    private void generate(CommandSender sender,
                          String[] args) {
        Optional<SimulationService.GenerateOptions> parsed = parseGenerate(args);
        if (parsed.isEmpty()) {
            sendUsage(sender, GENERATE_USAGE);
            return;
        }

        SimulationService.GenerateOptions options = parsed.get();
        if (options.count() <= 0) {
            send(sender, "invalid-count", Map.of());
            return;
        }

        pending.remove(sender.getName()); // a newer request replaces a waiting one

        if (options.count() > CONFIRM_THRESHOLD) {
            pending.put(
                    sender.getName(),
                    new Pending(options, System.currentTimeMillis() + CONFIRM_TIMEOUT_MS)
            );

            send(
                    sender,
                    "confirm-required",
                    Map.of("count", String.valueOf(options.count()))
            );
            return;
        }

        start(sender, options);
    }

    private void confirm(CommandSender sender) {
        Pending request = pending.remove(sender.getName());
        if (request == null || request.expired()) {
            send(sender, "nothing-to-confirm", Map.of());
            return;
        }

        start(sender, request.options());
    }

    private void start(CommandSender sender,
                       SimulationService.GenerateOptions options) {
        runExclusive(sender, "generate", () -> {
            send(
                    sender,
                    "started",
                    Map.of("count", String.valueOf(options.count()))
            );

            long[] lastReport = {System.currentTimeMillis()};

            SimulationService.Result result = plugin.services().simulation().generate(
                    options,
                    (completed, total) -> {
                        long now = System.currentTimeMillis();

                        if (completed == total || now - lastReport[0] < PROGRESS_INTERVAL_MS) {
                            return; // the result message covers 100%
                        }

                        lastReport[0] = now;

                        send(
                                sender,
                                "progress",
                                Map.of(
                                        "percent", String.valueOf(completed * 100L / total),
                                        "count", String.valueOf(completed),
                                        "total", String.valueOf(total)
                                )
                        );
                    }
            );

            send(
                    sender,
                    "result",
                    Map.of(
                            "auctions", String.valueOf(result.auctionsCreated()),
                            "bids", String.valueOf(result.bidsCreated()),
                            "purchases", String.valueOf(result.purchasesSimulated()),
                            "players", String.valueOf(result.playersUsed()),
                            "seed", String.valueOf(result.seed())
                    )
            );
        });
    }

    private void clear(CommandSender sender) {
        runExclusive(sender, "clear", () -> {
            int removed = plugin.services().simulation().clear();

            send(
                    sender,
                    "cleared",
                    Map.of("count", String.valueOf(removed))
            );
        });
    }

    private void status(CommandSender sender) {
        runGuarded(sender, "status", () -> {
            SimulationService.Status status = plugin.services().simulation().status();

            send(
                    sender,
                    "status",
                    Map.of(
                            "listings", String.valueOf(status.trackedListings()),
                            "players", String.valueOf(status.syntheticPlayers()),
                            "providers", String.valueOf(status.usableProviders())
                    )
            );
        });
    }

    // Execution

    // One generate or clear at a time, so a clear can't run underneath a generate

    private void runExclusive(CommandSender sender,
                              String action,
                              Runnable task) {
        if (!busy.compareAndSet(false, true)) {
            send(sender, "busy", Map.of());
            return;
        }

        runGuarded(sender, action, () -> {
            try {
                task.run();
            } finally {
                busy.set(false);
            }
        });
    }

    private void runGuarded(CommandSender sender,
                            String action,
                            Runnable task) {
        Scheduler.runAsync(() -> {
            try {
                task.run();
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Simulation '" + action + "' failed", e);
                send(sender, "failed", Map.of());
            }
        });
    }

    // Messaging

    private void send(CommandSender sender,
                      String key,
                      Map<String, String> placeholders) {
        Scheduler.runTargetAware(
                sender,
                () -> plugin.messenger().send(
                        sender,
                        plugin.configs().lang().get("general.simulate." + key),
                        placeholders
                )
        );
    }

    private void sendUsage(CommandSender sender,
                           String usage) {
        plugin.messenger().send(
                sender,
                plugin.configs().lang().get("errors.access.incorrect-usage"),
                Map.of("usage", usage)
        );
    }

    // Parsing

    // generate <amount> [type] [players=N] [seed=N]

    private Optional<SimulationService.GenerateOptions> parseGenerate(String[] args) {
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

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        return CommandDispatcher.filterPrefix(
                candidates(sender, args),
                args[args.length - 1]
        );
    }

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

        if (used.stream().noneMatch(arg -> arg.startsWith("players="))) {
            options.add("players=");
        }

        if (used.stream().noneMatch(arg -> arg.startsWith("seed="))) {
            options.add("seed=");
        }

        return options;
    }

    private record Pending(SimulationService.GenerateOptions options, long expiresAt) {

        boolean expired() {
            return System.currentTimeMillis() > expiresAt;
        }
    }
}