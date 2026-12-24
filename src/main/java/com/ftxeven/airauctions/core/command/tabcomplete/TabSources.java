package com.ftxeven.airauctions.core.command.tabcomplete;

import com.ftxeven.airauctions.core.command.argument.DurationUnits;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

// the named sources a tab-complete entry can list
public final class TabSources {

    public static final String ONLINE_PLAYERS = "ONLINE_PLAYERS";

    private final Map<String, Source> sources = new ConcurrentHashMap<>();
    private final Set<String> regionBound = ConcurrentHashMap.newKeySet();

    // 'selectors' gives the token typed for a selector's key, e.g. "all" to "@a"
    public static TabSources builtins(DurationUnits durations,
                                      Function<String, Optional<String>> selectors) {
        return new TabSources()
                .register(ONLINE_PLAYERS, (context, param) -> matching(
                        visibleNames(context.sender()),
                        context.partial(),
                        limit(param, Integer.MAX_VALUE)
                ))
                .register("ACTIONS", (context, param) -> allowedActions(context))
                .register("DURATION_UNITS", (context, param) -> durations.keys(param))
                .register("SELECTOR", (context, param) -> selectors.apply(param).map(List::of).orElse(List.of()));
    }

    public TabSources register(String name,
                               Source source) {
        sources.put(normalize(name), source);
        return this;
    }

    // for sources that read world or entity state, which only the sender's region thread may do
    public TabSources registerRegionBound(String name,
                                          Source source) {
        regionBound.add(normalize(name));
        return register(name, source);
    }

    public List<String> resolve(String token,
                                Context context) {
        String name = normalize(name(token));
        Source source = sources.get(name);

        if (source == null) {
            return List.of(token);
        }

        if (regionBound.contains(name)
                && context.sender() instanceof Entity entity
                && !Bukkit.isOwnedByCurrentRegion(entity)) {
            throw new RegionThreadRequired(name);
        }

        return source.suggest(context, param(token));
    }

    // Parsing

    // the two halves of a 'NAME:param' token
    public static String name(String token) {
        int colon = token.indexOf(':');
        return colon < 0 ? token : token.substring(0, colon);
    }

    public static @Nullable String param(String token) {
        int colon = token.indexOf(':');
        return colon < 0 ? null : token.substring(colon + 1);
    }

    public static int limit(@Nullable String param,
                            int fallback) {
        if (param == null) {
            return fallback;
        }

        try {
            return Math.max(0, Integer.parseInt(param.trim()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String normalize(String name) {
        return name.toUpperCase(Locale.ROOT);
    }

    // Matching

    public static List<String> matching(Collection<String> candidates,
                                        String typed) {
        return matching(candidates, typed, Integer.MAX_VALUE);
    }

    // the candidates starting with what was typed, ignoring case
    public static List<String> matching(Collection<String> candidates,
                                        String typed,
                                        int limit) {
        return candidates.stream()
                .filter(candidate -> candidate.regionMatches(true, 0, typed, 0, typed.length()))
                .limit(limit)
                .toList();
    }

    // Builtins

    // players hidden from the sender aren't suggested
    private static List<String> visibleNames(CommandSender sender) {
        return Bukkit.getOnlinePlayers().stream()
                .filter(player -> !(sender instanceof Player viewer) || viewer.canSee(player))
                .map(Player::getName)
                .toList();
    }

    // an action with its own '<base permission>.<action>' node is only suggested to who holds it
    private static List<String> allowedActions(Context context) {
        String base = context.basePermission();

        return context.actions().entrySet().stream()
                .filter(action -> base == null || base.isBlank()
                        || permitted(context.sender(), base + "." + action.getKey()))
                .map(Map.Entry::getValue)
                .toList();
    }

    private static boolean permitted(CommandSender sender,
                                     String node) {
        return Bukkit.getPluginManager().getPermission(node) == null || sender.hasPermission(node);
    }

    // Types

    @FunctionalInterface
    public interface Source {
        List<String> suggest(Context context,
                             @Nullable String param);
    }

    public record Context(CommandSender sender,
                          String[] args,
                          Map<String, String> actions,
                          @Nullable String basePermission
    ) {
        public String partial() {
            return args.length > 0 ? args[args.length - 1] : "";
        }
    }

    public static final class RegionThreadRequired extends RuntimeException {

        private RegionThreadRequired(String source) {
            super("tab source '" + source + "' must be resolved on the sender's region thread", null, false, false);
        }
    }
}