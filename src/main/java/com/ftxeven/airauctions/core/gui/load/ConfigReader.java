package com.ftxeven.airauctions.core.gui.load;

import com.ftxeven.airauctions.core.condition.ExprEvaluator;
import com.ftxeven.airauctions.core.config.SectionValues;
import com.ftxeven.airauctions.core.gui.config.*;
import com.ftxeven.airauctions.core.gui.config.Props.Field;
import com.ftxeven.airauctions.core.gui.config.Props.Schema;
import com.ftxeven.airauctions.core.gui.config.Schemas.ItemFields;
import com.ftxeven.airauctions.core.gui.config.SharedConfig.TemplateKind;
import com.ftxeven.airauctions.core.gui.config.Tiered.Tier;
import net.kyori.adventure.key.Key;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

// turns configuration sections into Props and Tiered, against the shared aliases, templates and fonts.
// One instance per load
public final class ConfigReader {

    private final Logger logger;
    private final AliasExpander aliases;
    private final Sections sections;
    private final Map<TemplateKind, Map<String, ConfigurationSection>> templates;
    private final Fonts fonts;
    private final Set<String> reported = ConcurrentHashMap.newKeySet();
    private final AtomicInteger errors = new AtomicInteger();

    public ConfigReader(Logger logger,
                        SharedConfig shared) {
        this.logger = logger;
        this.aliases = new AliasExpander(shared.aliases(), logger);
        this.sections = new Sections(this::warn);
        this.templates = shared.templates();
        this.fonts = shared.fonts();
    }

    public Logger logger() {
        return logger;
    }

    public AliasExpander aliases() {
        return aliases;
    }

    public Sections sections() {
        return sections;
    }

    public Fonts fonts() {
        return fonts;
    }

    // Reporting

    public void warn(String message) {
        if (reported.add(message)) {
            logger.warning(message);
        }
    }

    public void fail(String message) {
        errors.incrementAndGet();
        warn(message);
    }

    public int errors() {
        return errors.get();
    }

    // Reading

    public @Nullable Integer range(ConfigurationSection sec,
                                   String key,
                                   int min,
                                   int max,
                                   String label) {
        if (!sec.isSet(key)) {
            return null;
        }

        int value = sec.getInt(key);
        int clamped = Math.clamp(value, min, max);

        if (clamped != value) {
            warn("Invalid '" + key + ": " + value + "' in " + label + " (must be " + min + "-" + max + "), using " + clamped);
        }

        return clamped;
    }

    // between 'min' and 'max' numbers, each written as a number, as arithmetic or with placeholders. Null when what
    // is written can't be that
    public @Nullable List<String> numbers(ConfigurationSection sec,
                                          String key,
                                          int min,
                                          int max,
                                          String label) {
        List<String> values = aliases.expandAll(Sections.lines(sec, key), label + " " + key);

        if (values.size() >= min && values.size() <= max && values.stream()
                .allMatch(value -> !DialogConfig.literal(value) || Double.isFinite(ExprEvaluator.calculate(value)))) {
            return values;
        }

        warn("Invalid '" + key + ": " + values + "' in " + label + " (needs "
                + (min == max ? String.valueOf(min) : min + " or " + max) + " numbers), ignoring it");
        return null;
    }

    // a font guis/.fonts/ declares, without which what it draws can't be measured or placed
    public @Nullable Key font(ConfigurationSection sec,
                              String key,
                              String label) {
        String written = aliases.expand(sec.getString(key, ""), label + " " + key);
        Key font = Key.parseable(written) ? Key.key(written) : null;

        if (font == null || fonts.get(font) == null) {
            fail(label + " has '" + key + ": " + written + "', which isn't a font declared in guis/.fonts/");
            return null;
        }

        return font;
    }

    public ConfigurationSection extend(ConfigurationSection entry,
                                       TemplateKind kind,
                                       String label) {
        return Sections.extend(entry, name -> templates.getOrDefault(kind, Map.of()).get(name), logger, label);
    }

    public Props props(ConfigurationSection sec, Schema schema, String label) {
        Map<String, Object> values = new LinkedHashMap<>();

        for (Field<?> field : schema.fields()) {
            if (!sec.isSet(field.key())) {
                continue;
            }

            Object value = field.read(this, sec, label);

            if (value != null) {
                values.put(field.key(), value);
            }
        }

        return Props.of(values);
    }

    public Tiered tiered(ConfigurationSection resolved,
                         TemplateKind kind,
                         Schema schema,
                         String label) {
        return new Tiered(props(resolved, schema, label), chains(resolved, kind, schema, label));
    }

    private List<List<Tier>> chains(ConfigurationSection sec,
                                    TemplateKind kind,
                                    Schema schema,
                                    String label) {
        if (sec.isList("priority")) {
            List<Tier> chain = chain(sec.getMapList("priority"), kind, schema, label);
            return chain.isEmpty() ? List.of() : List.of(chain);
        }

        ConfigurationSection groups = sec.getConfigurationSection("priority");

        if (groups == null) {
            if (sec.isSet("priority")) {
                warn("'priority' in " + label + " must be a list of tiers or a map of named tier groups, ignoring");
            }

            return List.of();
        }

        List<List<Tier>> chains = new ArrayList<>();

        for (String name : groups.getKeys(false)) {
            if (!groups.isList(name)) {
                warn("Priority group '" + name + "' in " + label + " must be a list of tiers, skipping");
                continue;
            }

            List<Tier> chain = chain(groups.getMapList(name), kind, schema, label + " priority group '" + name + "'");

            if (!chain.isEmpty()) {
                chains.add(chain);
            }
        }

        return chains;
    }

    private List<Tier> chain(List<Map<?, ?>> raw,
                             TemplateKind kind,
                             Schema schema,
                             String label) {
        return SectionValues.<Tier>parseAll(raw, (entry, index) -> {
            List<String> conditions = entry.getStringList("conditions");

            if (conditions.isEmpty()) {
                warn("Priority tier #" + index + " in " + label + " has no conditions, skipping");
                return null;
            }

            String where = label + " priority tier #" + index;
            ConfigurationSection resolved = extend(entry, kind, where);

            sections.warnUnknown(resolved, schema.nestedKeys("layers", "conditions"), where);

            return new Tier(conditions, props(resolved, schema, where), chains(resolved, kind, schema, where));
        });
    }

    // Items

    public Tiered itemTemplate(ConfigurationSection sec,
                               String label) {
        return tiered(extend(sec, TemplateKind.ITEM, label), TemplateKind.ITEM, ItemFields.SCHEMA, label);
    }

    // 'size' is how many slots the GUI has to place items on
    public @Nullable ItemConfig item(@Nullable ConfigurationSection sec,
                                     String key,
                                     String guiId,
                                     int size) {
        if (sec == null) {
            return null;
        }

        String label = "GUI '" + guiId + "', item '" + key + "'";
        Set<Integer> slots = Sections.slots(sec.get("slots"), size, label, logger);

        if (slots.isEmpty()) {
            logger.warning("Item '" + key + "' in GUI '" + guiId + "' has no valid slots, it will never render");
        }

        Set<String> allowed = new HashSet<>(ItemConfig.KEYS);
        allowed.add("slots");

        ConfigurationSection resolved = extend(sec, TemplateKind.ITEM, label);
        sections.warnUnknown(resolved, allowed, label);

        return new ItemConfig(key, slots, tiered(resolved, TemplateKind.ITEM, ItemFields.SCHEMA, label));
    }
}