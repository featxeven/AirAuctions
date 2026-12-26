package com.ftxeven.airauctions.core.command.tabcomplete;

import com.ftxeven.airauctions.core.command.CommandSpec;
import com.ftxeven.airauctions.core.command.CommandSpec.TabEntry;
import com.ftxeven.airauctions.core.command.CommandSpec.TabPosition;
import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.message.Placeholders;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public final class TabCompleteEngine {

    private static final Pattern ARG_KEY = Pattern.compile("arg_(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ARG_TAG = Pattern.compile("%arg_(\\d+)%", Pattern.CASE_INSENSITIVE);
    // one word of a token, keeping "<...>" and "{...}" whole
    private static final Pattern WORD = Pattern.compile("(?:<[^>]*>|\\{[^}]*}|\\S)+");

    private final TabSources sources;
    private final ConditionEvaluator conditions;

    public TabCompleteEngine(TabSources sources,
                             ConditionEvaluator conditions) {
        this.sources = sources;
        this.conditions = conditions;
    }

    public List<String> complete(CommandSender sender,
                                 CommandSpec spec,
                                 @Nullable String basePermission,
                                 String[] args) {
        if (args.length == 0) {
            return List.of();
        }

        String partial = args[args.length - 1];
        TabSources.Context context = new TabSources.Context(sender, args, spec.actions(), basePermission);
        Set<String> suggestions = new LinkedHashSet<>();

        for (TabEntry entry : entries(args.length, spec.tabComplete())) {
            if (!passes(entry, context)) {
                continue;
            }

            for (String token : entry.sources()) {
                for (String value : expand(fill(token, args), context)) {
                    suggestions.add(entry.suffixMode() ? partial + value : value);
                }
            }
        }

        return TabSources.matching(suggestions, partial);
    }

    // Entries

    private List<TabEntry> entries(int number,
                                   Map<Integer, TabPosition> positions) {
        TabPosition position = positions.get(number);

        if (position == null) {
            return List.of();
        }

        TabPosition source = position.copies() ? positions.get(position.copyArg()) : null;

        if (source == null || source.copies()) {
            return position.entries();
        }

        Set<String> excluded = position.excludeSources().stream()
                .map(TabCompleteEngine::sourceName)
                .collect(Collectors.toSet());
        List<TabEntry> merged = new ArrayList<>();

        for (TabEntry entry : source.entries()) {
            List<String> kept = entry.sources().stream()
                    .filter(token -> !excluded.contains(sourceName(token)))
                    .toList();

            if (!kept.isEmpty()) {
                merged.add(new TabEntry(kept, entry.requires(), entry.conditions(), entry.suffixMode()));
            }
        }

        merged.addAll(position.entries());
        return merged;
    }

    private boolean passes(TabEntry entry,
                           TabSources.Context context) {
        CommandSender sender = context.sender();

        if (!entry.requires().isEmpty() && !sender.hasPermission(fill(entry.requires(), context.args()))) {
            return false;
        }

        if (entry.conditions().isEmpty()) {
            return true;
        }

        Function<String, String> placeholders = Placeholders.resolver(sender, Map.of());

        return conditions.evaluate(entry.conditions(), key -> {
            Matcher matcher = ARG_KEY.matcher(key);
            return matcher.matches() ? arg(context.args(), matcher.group(1)) : placeholders.apply(key);
        });
    }

    // "A B" zips two sources into one suggestion per pair
    private List<String> expand(String token,
                                TabSources.Context context) {
        List<List<String>> parts = WORD.matcher(token).results()
                .map(word -> sources.resolve(word.group(), context))
                .toList();

        if (parts.size() == 1) {
            return parts.getFirst();
        }

        int size = parts.stream().mapToInt(List::size).min().orElse(0);

        return IntStream.range(0, size)
                .mapToObj(i -> parts.stream().map(part -> part.get(i)).collect(Collectors.joining(" ")))
                .toList();
    }

    // Arguments

    private static String sourceName(String token) {
        return TabSources.name(token).toLowerCase(Locale.ROOT);
    }

    private static String fill(String text,
                               String[] args) {
        return ARG_TAG.matcher(text)
                .replaceAll(match -> Matcher.quoteReplacement(arg(args, match.group(1))));
    }

    private static String arg(String[] args,
                              String number) {
        int index = Integer.parseInt(number) - 1;
        return index >= 0 && index < args.length ? args[index] : "";
    }
}