package com.ftxeven.airauctions.core.command.tabcomplete;

import com.ftxeven.airauctions.core.command.argument.DurationUnits;
import com.ftxeven.airauctions.core.command.argument.Targets;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// the named sources a tab-complete entry can list
public final class TabSources {

    private final Map<String, Source> sources = new ConcurrentHashMap<>();

    public static TabSources builtins(DurationUnits durations,
                                      Targets targets) {
        return new TabSources()
                .register("ONLINE_PLAYERS", (context, param) -> matching(
                        visibleNames(context.sender()),
                        context.partial(),
                        limit(param, Integer.MAX_VALUE)
                ))
                .register("ACTIONS", (context, param) -> List.copyOf(context.actions().values()))
                .register("DURATION_UNITS", (context, param) -> durations.keys(param))
                .register("SELECTOR", (context, param) -> targets.token(param).map(List::of).orElse(List.of()));
    }

    public TabSources register(String name,
                               Source source) {
        sources.put(name.toUpperCase(Locale.ROOT), source);
        return this;
    }

    public List<String> resolve(String token,
                                Context context) {
        Source source = sources.get(name(token).toUpperCase(Locale.ROOT));
        return source != null ? source.suggest(context, param(token)) : List.of(token);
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

    // players hidden from the sender aren't suggested
    private static List<String> visibleNames(CommandSender sender) {
        return Bukkit.getOnlinePlayers().stream()
                .filter(player -> !(sender instanceof Player viewer) || viewer.canSee(player))
                .map(Player::getName)
                .toList();
    }

    // Types

    @FunctionalInterface
    public interface Source {
        List<String> suggest(Context context,
                             @Nullable String param);
    }

    public record Context(CommandSender sender,
                          String[] args,
                          Map<String, String> actions
    ) {
        public String partial() {
            return args.length > 0 ? args[args.length - 1] : "";
        }
    }
}