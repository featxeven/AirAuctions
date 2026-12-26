package com.ftxeven.airauctions.core.gui.load;

import com.ftxeven.airauctions.core.gui.config.SharedConfig.TemplateKind;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

public final class TemplateLoader {

    private static final String FOLDER = ".templates";

    private final Logger logger;
    private final Sections sections;
    private final Path guisFolder;

    private final Map<TemplateKind, Map<String, Source>> sources = new EnumMap<>(TemplateKind.class);
    private final Map<TemplateKind, Map<String, ConfigurationSection>> templates = new EnumMap<>(TemplateKind.class);
    private final Set<String> resolving = new LinkedHashSet<>();
    private boolean ok = true;

    public TemplateLoader(Logger logger,
                          Path guisFolder) {
        this.logger = logger;
        this.sections = new Sections(logger::warning);
        this.guisFolder = guisFolder;

        for (TemplateKind kind : TemplateKind.values()) {
            sources.put(kind, new LinkedHashMap<>());
            templates.put(kind, new LinkedHashMap<>());
        }
    }

    public boolean load() {
        boolean read = SharedFolder.read(guisFolder, FOLDER, logger, this::collect);
        sources.forEach((kind, byName) -> byName.keySet().forEach(name -> resolve(kind, name)));

        return read && ok;
    }

    public Map<TemplateKind, Map<String, ConfigurationSection>> templates() {
        return templates;
    }

    private void collect(YamlConfiguration yaml,
                         String label) {
        for (String key : yaml.getKeys(false)) {
            TemplateKind kind = TemplateKind.ofKey(key);

            if (kind == null) {
                logger.warning("Unknown key '" + key + "' in template file '" + label + "', ignoring it");
                continue;
            }

            ConfigurationSection section = yaml.getConfigurationSection(key);

            if (section == null) {
                logger.warning("'" + key + "' in template file '" + label + "' must be a map of templates, ignoring it");
                continue;
            }

            for (String name : section.getKeys(false)) {
                ConfigurationSection definition = section.getConfigurationSection(name);

                if (definition == null) {
                    logger.warning("The " + kind.label() + " template '" + name + "' in template file '" + label
                            + "' must be a map, ignoring it");
                    continue;
                }

                Source previous = sources.get(kind).putIfAbsent(name, new Source(definition, label));

                if (previous != null) {
                    logger.severe("The " + kind.label() + " template '" + name + "' is defined twice: in '"
                            + previous.file() + "' and in '" + label + "'");
                    ok = false;
                }
            }
        }
    }

    private @Nullable ConfigurationSection resolve(TemplateKind kind,
                                                   String name) {
        ConfigurationSection resolved = templates.get(kind).get(name);

        if (resolved != null) {
            return resolved;
        }

        Source source = sources.get(kind).get(name);

        if (source == null) {
            return null;
        }

        if (!resolving.add(name)) {
            logger.severe("The " + kind.label() + " template '" + name + "' ends up using itself: "
                    + String.join(" -> ", resolving) + " -> " + name);
            ok = false;
            return null;
        }

        String context = kind.label() + " template '" + name + "' (" + source.file() + ")";

        sections.warnUnknown(source.section(), kind.keys(), context);

        ConfigurationSection result = source.section();
        String parentName = result.getString("template", null);

        if (parentName != null) {
            ConfigurationSection parent = resolve(kind, parentName);

            if (parent != null) {
                result = Sections.extend(result, parent);
            } else if (!sources.get(kind).containsKey(parentName)) {
                logger.warning("Unknown template '" + parentName + "' referenced by " + context);
            }
        }

        if (kind == TemplateKind.LAYER) {
            breakLoops(result);
        }

        resolving.remove(name);
        templates.get(kind).put(name, result);

        return result;
    }

    // the layers inside a layer template use templates too, and one that leads back to it would never end:
    // it is reported like any other loop, and that layer does without its template
    private void breakLoops(ConfigurationSection layer) {
        ConfigurationSection layers = layer.getConfigurationSection("layers");

        if (layers == null) {
            return;
        }

        for (String key : layers.getKeys(false)) {
            ConfigurationSection child = layers.getConfigurationSection(key);

            if (child == null) {
                continue;
            }

            String used = child.getString("template");

            if (used != null
                    && sources.get(TemplateKind.LAYER).containsKey(used)
                    && resolve(TemplateKind.LAYER, used) == null) {
                child.set("template", null);
            }

            breakLoops(child);
        }
    }

    private record Source(ConfigurationSection section,
                          String file
    ) {
    }
}