package com.ftxeven.airauctions.config;

import com.ftxeven.airauctions.core.command.CommandSpec;
import com.ftxeven.airauctions.core.command.CommandSpec.TabEntry;
import com.ftxeven.airauctions.core.command.CommandSpec.TabPosition;
import com.ftxeven.airauctions.core.command.argument.DurationUnits.DurationUnit;
import com.ftxeven.airauctions.core.command.argument.Targets.Selector;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.function.Function;

public final class CommandsConfig extends BaseConfig {

    private volatile Map<String, Shortcut> shortcuts;
    private volatile Map<String, DurationUnit> durationUnits;
    private volatile Map<Selector, String> selectors;
    private volatile Map<String, Bundle> bundles;

    public CommandsConfig(JavaPlugin plugin) {
        super(plugin, "commands.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        Map<String, Shortcut> newShortcuts = readShortcuts(yaml.getConfigurationSection("shortcuts"));
        Map<String, DurationUnit> newDurationUnits = readDurationUnits(yaml.getConfigurationSection("duration-units"));
        Map<Selector, String> newSelectors = readSelectors(yaml.getConfigurationSection("selectors"));
        Map<String, Bundle> newBundles = readBundles(yaml.getConfigurationSection("commands"));

        shortcuts = newShortcuts;
        durationUnits = newDurationUnits;
        selectors = newSelectors;
        bundles = newBundles;
    }

    public Map<String, Shortcut> shortcuts() {
        return shortcuts;
    }

    public Map<String, DurationUnit> durationUnits() {
        return durationUnits;
    }

    /** selector to the token typed in commands, e.g. "@a" */
    public Map<Selector, String> selectors() {
        return selectors;
    }

    public Map<String, Bundle> bundles() {
        return bundles;
    }

    /** a command, or a subcommand of one, by its id */
    public Optional<CommandSpec> findCommand(String id) {
        return bundles.values().stream()
                .filter(Bundle::enabled)
                .flatMap(bundle -> find(bundle.commands(), id).stream())
                .findFirst();
    }

    /** the command config for id, or a disabled placeholder if it's missing or its bundle is disabled */
    public CommandSpec spec(String id) {
        return findCommand(id).orElseGet(() -> CommandSpec.disabled(id));
    }

    private static Optional<CommandSpec> find(Map<String, CommandSpec> commands,
                                              String id) {
        CommandSpec direct = commands.get(id);
        if (direct != null) {
            return Optional.of(direct);
        }

        for (CommandSpec command : commands.values()) {
            Optional<CommandSpec> nested = find(command.subcommands(), id);
            if (nested.isPresent()) {
                return nested;
            }
        }

        return Optional.empty();
    }

    // Section readers

    private Map<String, Shortcut> readShortcuts(ConfigurationSection sec) {
        if (sec == null) {
            return Map.of();
        }

        Map<String, Shortcut> shortcuts = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            Shortcut shortcut = readShortcut(sec.getConfigurationSection(key), key);
            if (shortcut != null) {
                shortcuts.put(key, shortcut);
            }
        }

        return Collections.unmodifiableMap(shortcuts);
    }

    private Shortcut readShortcut(ConfigurationSection sec,
                                  String key) {
        sec = orEmpty(sec);

        String runs = sec.getString("runs", "");
        if (runs.isBlank()) {
            plugin.getLogger().warning("Shortcut '" + key + "' in " + fileName() + " has no 'runs' value, skipping");
            return null;
        }

        return new Shortcut(runs, optionalStringList(sec, "aliases"));
    }

    private Map<String, DurationUnit> readDurationUnits(ConfigurationSection sec) {
        if (sec == null) {
            return Map.of();
        }

        Map<String, DurationUnit> units = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            ConfigurationSection unitSec = orEmpty(sec.getConfigurationSection(key));
            int ticks = getInt(unitSec, "ticks", 1);
            if (ticks < 1) {
                plugin.getLogger().warning("ticks must be at least 1 for duration unit '" + key + "' in " + fileName() + ", using 1");
                ticks = 1;
            }

            units.put(key, new DurationUnit(ticks));
        }

        return Collections.unmodifiableMap(units);
    }

    private Map<Selector, String> readSelectors(ConfigurationSection sec) {
        sec = orEmpty(sec);

        Map<Selector, String> tokens = new EnumMap<>(Selector.class);
        for (Selector selector : Selector.values()) {
            tokens.put(selector, readSelectorToken(sec, selector));
        }

        return Collections.unmodifiableMap(tokens);
    }

    private String readSelectorToken(ConfigurationSection sec,
                                     Selector selector) {
        String token = getString(sec, selector.key(), selector.fallback()).trim();
        if (token.isEmpty() || token.contains(" ")) {
            plugin.getLogger().warning("Selector '" + selector.key() + "' in " + fileName() + " must be a single word, using " + selector.fallback());
            return selector.fallback();
        }

        return token;
    }

    // Commands

    private Map<String, Bundle> readBundles(ConfigurationSection sec) {
        if (sec == null) {
            return Map.of();
        }

        Map<String, Bundle> bundles = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            bundles.put(key, readBundle(sec.getConfigurationSection(key), key));
        }

        return Collections.unmodifiableMap(bundles);
    }

    private Bundle readBundle(ConfigurationSection sec,
                              String id) {
        sec = orEmpty(sec);

        boolean enabled = getBoolean(sec, "enabled", true);

        if (!sec.isSet("bundle")) {
            return new Bundle(enabled, Map.of(id, readCommand(sec, id, id)));
        }

        if (!sec.isConfigurationSection("bundle")) {
            plugin.getLogger().warning("'bundle' for '" + id + "' in " + fileName() + " is not a valid map, skipping");
            return new Bundle(enabled, Map.of());
        }

        return new Bundle(enabled, readBundleCommands(sec.getConfigurationSection("bundle"), id));
    }

    private Map<String, CommandSpec> readBundleCommands(ConfigurationSection sec,
                                                        String bundleId) {
        Map<String, CommandSpec> commands = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            commands.put(key, readCommand(sec.getConfigurationSection(key), bundleId, key));
        }

        return Collections.unmodifiableMap(commands);
    }

    private CommandSpec readCommand(ConfigurationSection sec,
                                    String bundleId,
                                    String cmdId) {
        sec = orEmpty(sec);
        return new CommandSpec(
                getBoolean(sec, "enabled", true),
                getString(sec, "name", cmdId),
                optionalStringList(sec, "aliases"),
                getString(sec, "usage", ""),
                sec.getString("usage-others", ""),
                readLabelMap(sec.getConfigurationSection("actions")),
                readSubcommands(sec.getConfigurationSection("subcommands"), bundleId),
                readTabComplete(sec, bundleId, cmdId)
        );
    }

    private Map<String, CommandSpec> readSubcommands(ConfigurationSection sec,
                                                     String bundleId) {
        if (sec == null) {
            return Map.of();
        }

        Map<String, CommandSpec> subcommands = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            subcommands.put(key, readCommand(sec.getConfigurationSection(key), bundleId, key));
        }

        return Collections.unmodifiableMap(subcommands);
    }

    // Tab-complete

    // positions sit under 'tab-complete', or directly on the command when that section is omitted
    private Map<Integer, TabPosition> readTabComplete(ConfigurationSection cmdSec,
                                                      String bundleId,
                                                      String cmdId) {
        ConfigurationSection tabSec = cmdSec.getConfigurationSection("tab-complete");
        boolean wrapped = tabSec != null;
        if (!wrapped) {
            tabSec = cmdSec;
        }

        String context = bundleId + "." + cmdId;
        Map<Integer, TabPosition> positions = new LinkedHashMap<>();

        for (String key : tabSec.getKeys(false)) {
            int number;
            try {
                number = Integer.parseInt(key);
            } catch (NumberFormatException e) {
                if (wrapped) {
                    plugin.getLogger().warning("Tab-complete key '" + key + "' for '" + context + "' in " + fileName() + " is not a valid position number, skipping");
                }

                continue;
            }

            TabPosition position = readPosition(tabSec, key, context);
            if (position != null) {
                positions.put(number, position);
            }
        }

        validateCopyPositions(positions, context);
        return Collections.unmodifiableMap(positions);
    }

    // a copy-arg pointing at itself or at another copy-arg position can't be resolved
    private void validateCopyPositions(Map<Integer, TabPosition> positions,
                                       String context) {
        positions.replaceAll((number, position) -> {
            if (!position.copies()) {
                return position;
            }

            TabPosition source = positions.get(position.copyArg());
            if (position.copyArg() != number && (source == null || !source.copies())) {
                return position;
            }

            plugin.getLogger().warning("Tab-complete position " + number + " for '" + context + "' in " + fileName()
                    + " has a copy-arg pointing to itself or to another copy-arg position, ignoring");
            return TabPosition.of(List.of());
        });
    }

    private TabPosition readPosition(ConfigurationSection tabSec,
                                     String key,
                                     String context) {
        if (tabSec.isConfigurationSection(key)) {
            ConfigurationSection entrySec = tabSec.getConfigurationSection(key);
            if (entrySec.isSet("copy-arg")) {
                return readCopyPosition(entrySec, key, context);
            }

            return TabPosition.of(readEntries(entrySec, context, key));
        }

        if (tabSec.isList(key)) {
            return TabPosition.of(readEntries(tabSec.getList(key), context, key));
        }

        plugin.getLogger().warning("Tab-complete position '" + key + "' for '" + context + "' in " + fileName() + " is not a valid map or list, skipping");
        return null;
    }

    private TabPosition readCopyPosition(ConfigurationSection sec,
                                         String key,
                                         String context) {
        int copyArg = sec.getInt("copy-arg", -1);
        if (copyArg <= 0) {
            plugin.getLogger().warning("Invalid copy-arg at tab-complete position '" + key + "' for '" + context + "' in " + fileName() + ", skipping");
            return null;
        }

        return new TabPosition(
                copyArg,
                sec.getStringList("exclude-sources"),
                readEntries(sec.get("append-sources"), context, key)
        );
    }

    // a position's entries can be a single entry map, a list of entry maps, or a flat
    // list of literals (shorthand, collapsed to one sources-only entry)
    private List<TabEntry> readEntries(Object raw,
                                       String context,
                                       String position) {
        if (raw instanceof ConfigurationSection cs) {
            TabEntry entry = readEntry(cs, context, position);
            return entry != null ? List.of(entry) : List.of();
        }

        if (raw instanceof List<?> list) {
            if (list.isEmpty()) {
                return List.of();
            }

            if (list.getFirst() instanceof Map || list.getFirst() instanceof ConfigurationSection) {
                List<TabEntry> entries = new ArrayList<>();
                for (Object item : list) {
                    TabEntry entry = readEntry(item, context, position);
                    if (entry != null) {
                        entries.add(entry);
                    }
                }

                return List.copyOf(entries);
            }

            return List.of(new TabEntry(readSources(list), "", List.of(), false));
        }

        return List.of();
    }

    private TabEntry readEntry(Object raw,
                               String context,
                               String position) {
        Function<String, Object> field = fieldAccessor(raw);
        if (field == null) {
            plugin.getLogger().warning("Tab-complete entry at position '" + position + "' for '" + context + "' in " + fileName() + " is not a valid map, skipping");
            return null;
        }

        List<String> sources = readSources(field.apply("sources"));
        if (sources.isEmpty()) {
            plugin.getLogger().warning("Tab-complete entry at position '" + position + "' for '" + context + "' in " + fileName() + " has no sources");
        }

        return new TabEntry(
                sources,
                asString(field.apply("requires"), ""),
                toStringList(field.apply("conditions")),
                Boolean.TRUE.equals(field.apply("suffix-mode"))
        );
    }

    // an entry is a ConfigurationSection when it sits directly under a position, but a
    // raw Map when it's an element inside a YAML list - Bukkit only auto-wraps the former
    private static Function<String, Object> fieldAccessor(Object raw) {
        if (raw instanceof ConfigurationSection cs) {
            return cs::get;
        }

        if (raw instanceof Map<?, ?> map) {
            return map::get;
        }

        return null;
    }

    private static List<String> toStringList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }

        List<String> values = new ArrayList<>(list.size());
        for (Object item : list) {
            values.add(String.valueOf(item));
        }

        return List.copyOf(values);
    }

    // "<s, m, h>" in a flow list arrives split at its commas: put it back together
    private static List<String> readSources(Object raw) {
        List<String> merged = new ArrayList<>();
        StringBuilder open = null;

        for (String token : toStringList(raw)) {
            if (open != null) {
                open.append(", ").append(token);
                if (token.indexOf('>') >= 0) {
                    merged.add(open.toString());
                    open = null;
                }

                continue;
            }

            if (token.indexOf('<') >= 0 && token.indexOf('>') < 0) {
                open = new StringBuilder(token);
            } else {
                merged.add(token);
            }
        }

        if (open != null) {
            merged.add(open.toString()); // unterminated '<' with no matching '>'
        }

        return merged;
    }

    private static String asString(Object raw,
                                   String fallback) {
        return raw != null ? String.valueOf(raw) : fallback;
    }

    // Section types

    public record Shortcut(String runs,
                           List<String> aliases
    ) {
        public Shortcut {
            aliases = List.copyOf(aliases);
        }

        public String command() {
            return words()[0];
        }

        public List<String> args() {
            String[] words = words();
            return List.of(Arrays.copyOfRange(words, 1, words.length));
        }

        private String[] words() {
            return runs.trim().split("\\s+");
        }
    }

    public record Bundle(boolean enabled,
                         Map<String, CommandSpec> commands) {}
}