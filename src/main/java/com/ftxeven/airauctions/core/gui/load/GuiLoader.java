package com.ftxeven.airauctions.core.gui.load;

import com.ftxeven.airauctions.core.config.ResourceExtractor;
import com.ftxeven.airauctions.core.gui.action.Actions;
import com.ftxeven.airauctions.core.gui.config.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BiPredicate;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class GuiLoader {

    private static final String GUIS = "guis/";
    private static final Path SHARED_FILE = Path.of("shared.yml");

    // Folders of guis/ where nothing is looked up by file name: bundled files only fill them while they don't exist
    private static final Set<String> SEEDED_FOLDERS = Set.of(".templates");

    private static final Set<String> PACK_KEYS = Set.of("assets", "output", "namespace", "path");
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_-]+");
    private static final Pattern RESOURCE_PATH = Pattern.compile("[a-z0-9_-]+(/[a-z0-9_-]+)*");

    private final ResourceExtractor resourceExtractor;
    private final Logger logger;
    private final Path guisFolder;
    private final SettingsReader settingsReader;
    private final Set<String> layoutReplaceKeys;
    private final BiPredicate<String, Actions.Trait> traits;

    private volatile SharedConfig shared;
    private volatile ConfigReader reader;
    private volatile DialogReader dialogReader;
    private volatile Map<String, GuiConfig> definitions = Map.of();

    public GuiLoader(JavaPlugin plugin,
                     Set<String> layoutReplaceKeys,
                     boolean canHidePlayerInventory,
                     BiPredicate<String, Actions.Trait> traits) {
        this.resourceExtractor = new ResourceExtractor(plugin);
        this.logger = plugin.getLogger();
        this.guisFolder = plugin.getDataFolder().toPath().resolve("guis");
        this.settingsReader = new SettingsReader(logger, canHidePlayerInventory);
        this.layoutReplaceKeys = Set.copyOf(layoutReplaceKeys);
        this.traits = traits;
    }

    public boolean load() {
        boolean ok = reload();

        logger.info("Loaded " + definitions.size() + " GUIs"
                + (ok ? "" : " (with errors, see warnings above)"));

        return ok;
    }

    public boolean reload() {
        resourceExtractor.extract(GUIS, SEEDED_FOLDERS);
        return loadFromDisk();
    }

    public SharedConfig shared() {
        return shared;
    }

    // Reads blocks of config against the shared aliases and templates
    public ConfigReader reader() {
        return reader;
    }

    public Optional<GuiConfig> get(String id) {
        return Optional.ofNullable(definitions.get(id));
    }

    public Map<String, GuiConfig> all() {
        return definitions;
    }

    // Disk loading

    private boolean loadFromDisk() {
        try {
            Files.createDirectories(guisFolder);
        } catch (IOException e) {
            logger.severe("Could not create guis/ folder: " + e.getMessage());
            return false;
        }

        boolean ok = true;

        GuiSettings defaults = GuiSettings.DEFAULT;
        Map<String, String> aliases = Map.of();
        SharedConfig.Pack pack = SharedConfig.Pack.DEFAULT;

        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(guisFolder.resolve(SHARED_FILE).toFile());

            aliases = readAliases(yaml.getConfigurationSection("aliases"));
            defaults = settingsReader.readDefaults(
                    yaml.getConfigurationSection("defaults"),
                    new AliasExpander(aliases, logger),
                    "shared.yml defaults"
            );
            pack = readPack(yaml.getConfigurationSection("pack"));
        } catch (IOException e) {
            logger.severe("I/O error reading guis/shared.yml: " + e.getMessage());
            ok = false;
        } catch (InvalidConfigurationException e) {
            logger.severe("Malformed YAML in guis/shared.yml: " + e.getMessage());
            ok = false;
        }

        TemplateLoader templates = new TemplateLoader(logger, guisFolder);
        ok &= templates.load();

        SharedConfig newShared = new SharedConfig(defaults, aliases, templates.templates(), pack);

        reader = new ConfigReader(logger, newShared);
        dialogReader = new DialogReader(reader, traits);

        List<Path> ymlFiles;

        try (Stream<Path> walk = Files.walk(guisFolder)) {
            ymlFiles = walk
                    .filter(path -> isGui(guisFolder.relativize(path)))
                    .toList();
        } catch (IOException e) {
            logger.severe("Could not walk guis/ folder: " + e.getMessage());
            return false;
        }

        Map<String, GuiConfig> newDefinitions = new LinkedHashMap<>();

        for (Path path : ymlFiles) {
            String id = guisFolder.relativize(path).toString()
                    .replace(File.separatorChar, '/')
                    .replaceAll("\\.yml$", "");

            try {
                GuiConfig definition = readDefinition(path.toFile(), id, newShared);

                if (definition == null) {
                    ok = false;
                    continue;
                }

                newDefinitions.put(id, definition);
            } catch (IOException e) {
                logger.warning("I/O error reading GUI '" + id + "' (" + path + "): " + e.getMessage());
                ok = false;
            } catch (InvalidConfigurationException e) {
                logger.warning("Malformed YAML in GUI '" + id + "' (" + path + "): " + e.getMessage());
                ok = false;
            }
        }

        validateReferences(newDefinitions);

        shared = newShared;
        definitions = Collections.unmodifiableMap(newDefinitions);

        return ok;
    }

    private static boolean isGui(Path relativeToGuisFolder) {
        if (!relativeToGuisFolder.toString().endsWith(".yml") || relativeToGuisFolder.equals(SHARED_FILE)) {
            return false;
        }

        for (Path segment : relativeToGuisFolder) {
            if (segment.toString().startsWith(".")) {
                return false;
            }
        }

        return true;
    }

    // shared.yml

    private Map<String, String> readAliases(@Nullable ConfigurationSection aliasSec) {
        Map<String, String> aliases = new LinkedHashMap<>();

        if (aliasSec != null) {
            for (String key : aliasSec.getKeys(false)) {
                aliases.put(key, aliasSec.getString(key, ""));
            }
        }

        return aliases;
    }

    private SharedConfig.Pack readPack(@Nullable ConfigurationSection sec) {
        SharedConfig.Pack base = SharedConfig.Pack.DEFAULT;

        if (sec == null) {
            return base;
        }

        new Sections(logger::warning).warnUnknown(sec, PACK_KEYS, "shared.yml pack");

        return new SharedConfig.Pack(
                sec.getString("assets", base.assets()),
                sec.getString("output", base.output()),
                packName(sec, "namespace", NAMESPACE, base.namespace()),
                packName(sec, "path", RESOURCE_PATH, base.path()));
    }

    private String packName(ConfigurationSection sec,
                            String key,
                            Pattern format,
                            String otherwise) {
        String value = sec.getString(key, otherwise);

        if (format.matcher(value).matches()) {
            return value;
        }

        logger.warning("Invalid 'pack." + key + ": " + value + "' in shared.yml, using " + otherwise);
        return otherwise;
    }

    // Per-GUI files

    private @Nullable GuiConfig readDefinition(File file,
                                               String id,
                                               SharedConfig shared) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);

        ConfigurationSection settingsSec = yaml.getConfigurationSection("settings");
        ConfigurationSection pagesSec = yaml.getConfigurationSection("pages");

        settingsReader.check(settingsSec, describe(id, "") + " settings");
        checkPageSettings(pagesSec, id);

        Variant base = readVariant(
                settingsSec,
                yaml.getConfigurationSection("items"),
                yaml.getConfigurationSection("layout"),
                yaml.getConfigurationSection("dialog"),
                null,
                id,
                "",
                shared
        );

        if (base == null) {
            return null;
        }

        return base.config(
                id,
                readContexts(yaml.getConfigurationSection("contexts"), id, shared, base, pagesSec),
                readPages(pagesSec, id, "", shared, base));
    }

    private static String describe(String id,
                                   String label) {
        return label.isEmpty()
                ? "GUI '" + id + "'"
                : "GUI '" + id + "', " + label;
    }

    // resolves one variant of a GUI (the file itself, a context or a page) from its raw sections, on top of
    // shared.yml 'defaults'. 'beneath' is the variant this one was laid over, so that what is identical to it is
    // not read twice
    private @Nullable Variant readVariant(@Nullable ConfigurationSection settingsSec,
                                          @Nullable ConfigurationSection itemsSec,
                                          @Nullable ConfigurationSection layoutSec,
                                          @Nullable ConfigurationSection dialogSec,
                                          @Nullable Variant beneath,
                                          String id,
                                          String label,
                                          SharedConfig shared) {
        String context = describe(id, label);

        GuiSettings settings = settingsReader.read(
                settingsSec,
                shared.defaults(),
                dialogSec != null,
                reader.aliases(),
                context + " settings"
        );

        boolean inventory = settings.renderer() == GuiSettings.Renderer.INVENTORY || itemsSec != null;

        if (inventory && settings.inventory().rows() == 0) {
            logger.warning(context + " is shown as an inventory but sets no 'inventory.rows' (1-6), skipping it");
            return null;
        }

        DialogConfig dialog = null;

        if (settings.renderer() == GuiSettings.Renderer.DIALOG) {
            dialog = readDialog(dialogSec, settings, beneath, context);

            if (dialog == null) {
                return null;
            }
        }

        Map<String, ItemConfig> items = readItems(itemsSec, id, settings.inventory().size());

        return new Variant(settingsSec, itemsSec, layoutSec, dialogSec, settings, items, dialog);
    }

    private @Nullable DialogConfig readDialog(@Nullable ConfigurationSection dialogSec,
                                              GuiSettings settings,
                                              @Nullable Variant beneath,
                                              String context) {
        if (dialogSec == null) {
            logger.warning(context + " is shown as a dialog but has no 'dialog' section, skipping it");
            return null;
        }

        if (beneath != null
                && beneath.dialog() != null
                && beneath.dialogSec() == dialogSec
                && beneath.settings().dialog().equals(settings.dialog())) {
            return beneath.dialog();
        }

        DialogConfig dialog = dialogReader.read(dialogSec, settings.dialog(), context);

        if (dialog == null) {
            logger.warning(context + " has a dialog that can't be loaded, skipping it");
        }

        return dialog;
    }

    private void checkPageSettings(@Nullable ConfigurationSection pagesSec,
                                   String id) {
        if (pagesSec == null) {
            return;
        }

        for (String pageKey : pagesSec.getKeys(false)) {
            ConfigurationSection entry = pagesSec.getConfigurationSection(pageKey);

            if (entry != null) {
                settingsReader.check(
                        entry.getConfigurationSection("settings"),
                        "GUI '" + id + "', pages.'" + pageKey + "' settings"
                );
            }
        }
    }

    private Map<String, ItemConfig> readItems(@Nullable ConfigurationSection itemsSec,
                                              String guiId,
                                              int size) {
        Map<String, ItemConfig> items = new LinkedHashMap<>();
        Map<Integer, String> owner = new HashMap<>();

        if (itemsSec != null) {
            for (String key : itemsSec.getKeys(false)) {
                ItemConfig item = reader.item(itemsSec.getConfigurationSection(key), key, guiId, size);

                if (item == null) {
                    continue;
                }

                for (int slot : item.slots()) {
                    String previousKey = owner.put(slot, key);

                    if (previousKey != null) {
                        ItemConfig previous = items.get(previousKey);
                        Set<Integer> remaining = new LinkedHashSet<>(previous.slots());

                        remaining.remove(slot);

                        items.put(
                                previousKey,
                                new ItemConfig(previous.key(), remaining, previous.template())
                        );
                    }
                }

                items.put(key, item);
            }
        }

        return items;
    }

    private Map<String, GuiConfig> readContexts(@Nullable ConfigurationSection sec,
                                                String id,
                                                SharedConfig shared,
                                                Variant base,
                                                @Nullable ConfigurationSection pagesSec) {
        if (sec == null) {
            return Map.of();
        }

        Map<String, GuiConfig> contexts = new LinkedHashMap<>();

        for (String pathKey : sec.getKeys(false)) {
            ConfigurationSection entry = sec.getConfigurationSection(pathKey);

            if (entry == null) {
                continue;
            }

            String label = "contexts.'" + pathKey + "'";

            settingsReader.check(entry.getConfigurationSection("settings"), describe(id, label) + " settings");

            Variant variant = overlay(entry, base, id, shared, label);

            contexts.put(pathKey, variant.config(id, Map.of(), readPages(pagesSec, id, label + " ", shared, variant)));
        }

        return contexts;
    }

    private Map<Integer, GuiConfig> readPages(@Nullable ConfigurationSection sec,
                                              String id,
                                              String scope,
                                              SharedConfig shared,
                                              Variant base) {
        if (sec == null) {
            return Map.of();
        }

        int pageLimit = base.settings().pageLimit(base.settings().renderer());
        Map<Integer, Variant> built = new LinkedHashMap<>();

        for (String pageKey : sec.getKeys(false)) {
            ConfigurationSection entry = sec.getConfigurationSection(pageKey);

            if (entry == null) {
                continue;
            }

            String label = scope + "pages.'" + pageKey + "'";
            Set<Integer> numbers = Sections.slots(pageKey, describe(id, label), logger);

            // pages that reach this block with the same variant beneath it share one parsed copy of it
            Map<Variant, Variant> laid = new IdentityHashMap<>();

            for (int page : numbers) {
                if (page < 1) {
                    logger.warning("Page " + page + " in " + describe(id, label) + " must be 1 or higher, skipping");
                    continue;
                }

                if (pageLimit > 0 && page > pageLimit) {
                    logger.warning("Page " + page + " in " + describe(id, label) + " is beyond the GUI's 'pages: "
                            + pageLimit + "', it won't show there");
                }

                Variant beneath = built.getOrDefault(page, base);

                built.put(page, laid.computeIfAbsent(beneath, below -> overlay(entry, below, id, shared, label)));
            }
        }

        Map<Integer, GuiConfig> pages = new LinkedHashMap<>();

        built.forEach((page, variant) -> pages.put(page, new GuiConfig(
                id, variant.settings(), variant.items(), variant.layoutSec(),
                variant.dialog() != null ? variant.dialog() : base.dialog(), Map.of(), Map.of())));

        return pages;
    }

    // one override entry (a context or a page block) merged onto what's beneath it
    // An entry that can't be applied leaves what is beneath it as it was.
    private Variant overlay(ConfigurationSection entry,
                            Variant base,
                            String id,
                            SharedConfig shared,
                            String label) {
        ConfigurationSection layoutOverride = entry.getConfigurationSection("layout");
        ConfigurationSection dialogOverride = entry.getConfigurationSection("dialog");
        ConfigurationSection settingsOverride = entry.getConfigurationSection("settings");

        Variant variant = readVariant(
                Sections.merge(base.settingsSec(), settingsOverride, false),
                // overridden items go last, so they win shared slots
                Sections.merge(base.itemsSec(), entry.getConfigurationSection("items"), true),
                replaceFullReplaceKeys(
                        base.layoutSec(),
                        layoutOverride,
                        Sections.merge(base.layoutSec(), layoutOverride, false)
                ),
                Sections.merge(base.dialogSec(), dialogOverride, false),
                base,
                id,
                label,
                shared
        );

        return variant != null ? variant : base;
    }

    private @Nullable ConfigurationSection replaceFullReplaceKeys(@Nullable ConfigurationSection base,
                                                                  @Nullable ConfigurationSection override,
                                                                  @Nullable ConfigurationSection merged) {
        if (merged == null || base == null || override == null) {
            return merged;
        }

        for (String key : layoutReplaceKeys) {
            ConfigurationSection baseSection = base.getConfigurationSection(key);
            ConfigurationSection overrideSection = override.getConfigurationSection(key);

            if (baseSection != null && overrideSection != null) {
                Sections.replace(merged, key, overrideSection);
            }
        }

        return merged;
    }

    private void validateReferences(Map<String, GuiConfig> definitions) {
        for (GuiConfig config : definitions.values()) {
            validateFallback(config, "settings", config.settings(), definitions);

            config.contexts().forEach((pathKey, override) -> {
                for (String sourceGuiId : pathKey.split("\\|")) {
                    if (!definitions.containsKey(sourceGuiId)) {
                        logger.warning("GUI '" + config.id() + "' declares a context for unknown source GUI '"
                                + sourceGuiId + "' (from context key '" + pathKey + "')");
                    }
                }

                validateFallback(config, "context '" + pathKey + "'", override.settings(), definitions);
            });
        }
    }

    private void validateFallback(GuiConfig config,
                                  String where,
                                  GuiSettings settings,
                                  Map<String, GuiConfig> definitions) {
        String fallback = settings.fallback();

        if (fallback != null && !definitions.containsKey(fallback)) {
            logger.warning("GUI '" + config.id() + "' names unknown fallback GUI '" + fallback
                    + "' (in its " + where + ")");
        }
    }

    // A GUI's settings/items/layout/dialog as the raw sections they were read from plus what those parsed to,
    // so a context (and then a page) can be layered on top
    private record Variant(@Nullable ConfigurationSection settingsSec,
                           @Nullable ConfigurationSection itemsSec,
                           @Nullable ConfigurationSection layoutSec,
                           @Nullable ConfigurationSection dialogSec,
                           GuiSettings settings,
                           Map<String, ItemConfig> items,
                           @Nullable DialogConfig dialog
    ) {
        private GuiConfig config(String id,
                                 Map<String, GuiConfig> contexts,
                                 Map<Integer, GuiConfig> pages) {
            return new GuiConfig(id, settings, items, layoutSec, dialog, contexts, pages);
        }
    }
}