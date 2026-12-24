package com.ftxeven.airauctions.core.command;

import com.ftxeven.airauctions.core.command.tabcomplete.TabSources;

import java.util.*;

// what a commands file says about one command
public record CommandSpec(boolean enabled,
                          String name,
                          List<String> aliases,
                          String usage,
                          String usageOthers,
                          Map<String, String> actions,
                          Map<String, CommandSpec> subcommands,
                          Map<Integer, TabPosition> tabComplete
) {
    public CommandSpec {
        aliases = List.copyOf(aliases);
        actions = Collections.unmodifiableMap(new LinkedHashMap<>(actions));
        subcommands = Collections.unmodifiableMap(new LinkedHashMap<>(subcommands));
        tabComplete = Map.copyOf(tabComplete);
    }

    public static CommandSpec disabled(String id) {
        return new CommandSpec(false, id, List.of(), "", "", Map.of(), Map.of(), Map.of());
    }

    // the first enabled command of 'commands' answering to 'label', with its id
    public static Optional<Map.Entry<String, CommandSpec>> match(Map<String, CommandSpec> commands,
                                                                 String label) {
        return commands.entrySet().stream()
                .filter(entry -> entry.getValue().enabled() && entry.getValue().matches(label))
                .findFirst();
    }

    public boolean matches(String label) {
        return name.equalsIgnoreCase(label) || aliases.stream().anyMatch(label::equalsIgnoreCase);
    }

    public String usage(boolean others) {
        return others && !usageOthers.isBlank() ? usageOthers : usage;
    }

    // the key of the action whose configured label was typed
    public Optional<String> action(String typed) {
        return actions.entrySet().stream()
                .filter(entry -> entry.getValue().equalsIgnoreCase(typed))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    // what follows 'SOURCE:' at an argument position, empty when nothing narrows it
    public String sourceParam(int position,
                              String source) {
        TabPosition written = tabComplete.get(position);

        if (written == null) {
            return "";
        }

        return written.entries().stream()
                .flatMap(entry -> entry.sources().stream())
                .filter(token -> TabSources.name(token).equalsIgnoreCase(source))
                .findFirst()
                .map(TabSources::param)
                .orElse("");
    }

    // Types

    // what one argument position suggests. A 'copyArg' above 0 starts from the entries of that position, without
    // 'excludeSources', and adds its own
    public record TabPosition(int copyArg,
                              List<String> excludeSources,
                              List<TabEntry> entries
    ) {
        public TabPosition {
            excludeSources = List.copyOf(excludeSources);
            entries = List.copyOf(entries);
        }

        public static TabPosition of(List<TabEntry> entries) {
            return new TabPosition(0, List.of(), entries);
        }

        public boolean copies() {
            return copyArg > 0;
        }
    }

    public record TabEntry(List<String> sources,
                           String requires,
                           List<String> conditions,
                           boolean suffixMode
    ) {
        public TabEntry {
            sources = List.copyOf(sources);
            conditions = List.copyOf(conditions);
        }
    }
}