package com.ftxeven.airauctions.core.command;

import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import com.ftxeven.airauctions.core.command.CommandHandler.Invocation;
import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;
import com.ftxeven.airauctions.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.stream.Stream;

// puts handlers on the server's command map, takes them off again, and answers their tab-complete async
public final class CommandRegistrar implements Listener {

    private final CommandDispatcher dispatcher;
    private final Logger logger;
    private final String namespace;
    private final CommandMap commandMap = Bukkit.getCommandMap();
    // only labels the server actually gave us
    private final Map<String, Root> owned = new ConcurrentHashMap<>();

    public CommandRegistrar(Plugin plugin,
                            CommandDispatcher dispatcher) {
        this.dispatcher = dispatcher;
        this.logger = plugin.getLogger();
        this.namespace = plugin.getName().toLowerCase(Locale.ROOT);
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    // every label this registrar got from the server, the namespaced ones included
    public Set<String> labels() {
        return Set.copyOf(owned.keySet());
    }

    // Registration

    public void register(CommandHandler handler) {
        register(handler.name(), handler.aliases(), handler, List.of());
    }

    // 'fixed' arguments go before whatever is typed, which is what a shortcut is
    public void register(String name,
                         List<String> aliases,
                         CommandHandler handler,
                         List<String> fixed) {
        Root command = new Root(name, handler, fixed);
        command.setAliases(aliases);
        command.setPermission(handler.permission());
        command.setDescription(handler.description());
        commandMap.register(namespace, command);

        Stream.concat(Stream.of(name), aliases.stream())
                .map(label -> label.toLowerCase(Locale.ROOT))
                .flatMap(label -> Stream.of(label, namespace + ":" + label))
                .filter(label -> commandMap.getCommand(label) == command)
                .forEach(label -> owned.put(label, command));
    }

    public void unregisterAll() {
        Map<String, Command> known = commandMap.getKnownCommands();

        owned.forEach((label, command) -> {
            if (known.get(label) == command) {
                known.remove(label);
            }

            command.unregister(commandMap);
        });
        owned.clear();
    }

    public void refreshClients() {
        Bukkit.getOnlinePlayers().forEach(player -> Scheduler.runEntity(player, player::updateCommands));
    }

    // Tab-complete

    @EventHandler(ignoreCancelled = true)
    public void onTabComplete(AsyncTabCompleteEvent event) {
        String buffer = event.getBuffer();

        if (event.isHandled() || !event.isCommand() || !buffer.startsWith("/")
                || !(event.getSender() instanceof Player player)) {
            return;
        }

        String[] parts = buffer.substring(1).split(" ", -1);
        Root command = parts.length > 1 ? owned.get(parts[0].toLowerCase(Locale.ROOT)) : null;

        if (command == null) {
            return;
        }

        try {
            event.setCompletions(command.tabComplete(
                    player,
                    parts[0],
                    Arrays.copyOfRange(parts, 1, parts.length)
            ));
            event.setHandled(true);
        } catch (TabSources.RegionThreadRequired ignored) {
            // left unhandled, so the server completes it on the sender's region thread
        } catch (RuntimeException e) {
            logger.warning("Async tab-complete failed for '/" + parts[0] + "', falling back to sync: " + e);
        }
    }

    // Internal types

    private final class Root extends Command {

        private final CommandHandler handler;
        private final List<String> fixed;

        private Root(String name,
                     CommandHandler handler,
                     List<String> fixed) {
            super(name);
            this.handler = handler;
            this.fixed = fixed;
        }

        @Override
        public boolean execute(CommandSender sender,
                               String label,
                               String[] args) {
            Invocation invocation = new Invocation(sender, label, null, withFixed(args), fixed.size());
            dispatcher.dispatch(handler, invocation);
            return true;
        }

        @Override
        public List<String> tabComplete(CommandSender sender,
                                        String alias,
                                        String[] args) {
            return dispatcher.complete(handler, sender, withFixed(args));
        }

        private String[] withFixed(String[] args) {
            return Stream.concat(fixed.stream(), Arrays.stream(args)).toArray(String[]::new);
        }
    }
}