package com.ftxeven.airauctions.core.gui.load;

import com.ftxeven.airauctions.core.gui.config.SharedConfig.TemplateKind;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Stream;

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
        this.sections = new Sections(logger);
        this.guisFolder = guisFolder;

        for (TemplateKind kind : TemplateKind.values()) {
            sources.put(kind, new LinkedHashMap<>());
            templates.put(kind, new LinkedHashMap<>());
        }
    }

    public boolean load() {
        Path folder = guisFolder.resolve(FOLDER);

        if (!Files.isDirectory(folder)) {
            return true;
        }

        List<Path> files;

        try (Stream<Path> walk = Files.walk(folder)) {
            files = walk
                    .filter(path -> path.toString().endsWith(".yml"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            logger.severe("Could not walk guis/" + FOLDER + " folder: " + e.getMessage());
            return false;
        }

        files.forEach(this::collect);
        sources.forEach((kind, byName) -> byName.keySet().forEach(name -> resolve(kind, name)));

        return ok;
    }

    public Map<TemplateKind, Map<String, ConfigurationSection>> templates() {
        return templates;
    }

    private void collect(Path file) {
        String label = guisFolder.relativize(file).toString().replace(File.separatorChar, '/');
        YamlConfiguration yaml = new YamlConfiguration();

        try {
            yaml.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            logger.severe("Could not read template file '" + label + "': " + e.getMessage());
            ok = false;
            return;
        }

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

        resolving.remove(name);
        templates.get(kind).put(name, result);

        return result;
    }

    private record Source(ConfigurationSection section,
                          String file
    ) {
    }
}