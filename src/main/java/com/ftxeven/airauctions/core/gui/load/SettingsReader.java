package com.ftxeven.airauctions.core.gui.load;

import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.prompt.PromptType;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.function.BiFunction;
import java.util.logging.Logger;

public final class SettingsReader {

    private static final Set<String> SETTINGS_KEYS = Set.of(
            "renderer",
            "fallback",
            "title",
            "enabled",
            "trim-lore",
            "inventory",
            "dialog",
            "prompt"
    );

    private static final Set<String> INVENTORY_GROUP_KEYS = Set.of(
            "title",
            "enabled",
            "trim-lore",
            "rows",
            "hide-player-inventory",
            "pages",
            "force-reopen",
            "refresh-interval",
            "open-actions",
            "close-actions"
    );

    private static final Set<String> DIALOG_GROUP_KEYS = Set.of(
            "title",
            "enabled",
            "trim-lore",
            "can-close",
            "after-action",
            "action-timeout",
            "refresh-interval",
            "pages"
    );

    private static final Set<String> PROMPT_GROUP_KEYS = Set.of("type", "fallback");

    private final Logger logger;
    private final Sections sections;
    private final boolean canHidePlayerInventory;

    public SettingsReader(Logger logger,
                          boolean canHidePlayerInventory) {
        this.logger = logger;
        this.sections = new Sections(logger::warning);
        this.canHidePlayerInventory = canHidePlayerInventory;
    }

    public GuiSettings readDefaults(@Nullable ConfigurationSection sec,
                                    AliasExpander expander,
                                    String context) {
        check(sec, context);
        return read(sec, GuiSettings.DEFAULT, true, expander, context);
    }

    public void check(@Nullable ConfigurationSection sec,
                      String context) {
        if (sec == null) {
            return;
        }

        sections.warnUnknown(sec, SETTINGS_KEYS, context, SettingsReader::misplacedHint);
        sections.warnUnknown(sec.getConfigurationSection("inventory"), INVENTORY_GROUP_KEYS, context + " inventory");
        sections.warnUnknown(sec.getConfigurationSection("dialog"), DIALOG_GROUP_KEYS, context + " dialog");
        sections.warnUnknown(sec.getConfigurationSection("prompt"), PROMPT_GROUP_KEYS, context + " prompt");
    }

    // resolves a settings block on top of 'inherited'
    public GuiSettings read(@Nullable ConfigurationSection sec,
                            GuiSettings inherited,
                            boolean dialogDefined,
                            AliasExpander expander,
                            String context) {
        ConfigurationSection settings = sec != null ? sec : new MemoryConfiguration();

        return new GuiSettings(
                renderer(settings, inherited, dialogDefined, context),
                settings.isSet("fallback") ? settings.getString("fallback") : inherited.fallback(),
                readInventory(settings, group(settings, "inventory"), inherited.inventory(), expander, context),
                readDialog(settings, group(settings, "dialog"), inherited.dialog(), expander, context),
                readPrompt(group(settings, "prompt"), inherited.prompt(), context)
        );
    }

    private GuiSettings.Renderer renderer(ConfigurationSection settings,
                                          GuiSettings inherited,
                                          boolean dialogDefined,
                                          String context) {
        GuiSettings.Renderer implicit = dialogDefined
                ? inherited.renderer()
                : GuiSettings.Renderer.INVENTORY;

        return sections.enumOr(settings, "renderer", GuiSettings.Renderer.class, implicit, "renderer", context);
    }

    private GuiSettings.Inventory readInventory(ConfigurationSection direct,
                                                ConfigurationSection group,
                                                GuiSettings.Inventory inherited,
                                                AliasExpander expander,
                                                String context) {
        return new GuiSettings.Inventory(
                either(direct, group, "title", inherited.title(),
                        (sec, key) -> expander.expand(sec.getString(key, ""), context + " inventory title")),
                either(direct, group, "enabled", inherited.enabled(),
                        (sec, key) -> sec.getBoolean(key)),
                either(direct, group, "trim-lore", inherited.trimLore(),
                        (sec, key) -> sec.getBoolean(key)),
                only(group, "rows", inherited.rows(),
                        (sec, key) -> clampRows(sec.getInt(key), context)),
                only(group, "hide-player-inventory", inherited.hidePlayerInventory(),
                        (sec, key) -> sec.getBoolean(key) && canHide(context)),
                only(group, "pages", inherited.pages(),
                        (sec, key) -> atLeastOne(sec.getInt(key), inherited.pages(), "inventory.pages", context)),
                only(group, "force-reopen", inherited.forceReopen(),
                        (sec, key) -> sec.getBoolean(key)),
                only(group, "refresh-interval", inherited.refreshInterval(),
                        (sec, key) -> sec.getInt(key)),
                only(group, "open-actions", inherited.openActions(),
                        (sec, key) -> expander.expandAll(sec.getStringList(key), context + " inventory open-actions")),
                only(group, "close-actions", inherited.closeActions(),
                        (sec, key) -> expander.expandAll(sec.getStringList(key), context + " inventory close-actions"))
        );
    }

    private GuiSettings.Dialog readDialog(ConfigurationSection direct,
                                          ConfigurationSection group,
                                          GuiSettings.Dialog inherited,
                                          AliasExpander expander,
                                          String context) {
        return new GuiSettings.Dialog(
                either(direct, group, "title", inherited.title(),
                        (sec, key) -> expander.expand(sec.getString(key, ""), context + " dialog title")),
                either(direct, group, "enabled", inherited.enabled(),
                        (sec, key) -> sec.getBoolean(key)),
                either(direct, group, "trim-lore", inherited.trimLore(),
                        (sec, key) -> sec.getBoolean(key)),
                only(group, "can-close", inherited.canClose(),
                        (sec, key) -> sec.getBoolean(key)),
                sections.enumOr(group, "after-action", GuiSettings.Dialog.AfterAction.class,
                        inherited.afterAction(), "dialog.after-action", context),
                only(group, "action-timeout", inherited.actionTimeout(),
                        (sec, key) -> atLeastOne(sec.getInt(key), inherited.actionTimeout(), "dialog.action-timeout", context)),
                only(group, "refresh-interval", inherited.refreshInterval(),
                        (sec, key) -> sec.getInt(key)),
                only(group, "pages", inherited.pages(),
                        (sec, key) -> atLeastOne(sec.getInt(key), inherited.pages(), "dialog.pages", context))
        );
    }

    private GuiSettings.Prompt readPrompt(ConfigurationSection group,
                                          GuiSettings.Prompt inherited,
                                          String context) {
        PromptType type = sections.enumOr(group, "type", PromptType.class, inherited.type(), "prompt.type", context);
        PromptType fallback = sections.enumOr(group, "fallback", PromptType.class, inherited.fallback(), "prompt.fallback", context);

        if (fallback == PromptType.DIALOG) {
            logger.warning("Invalid 'prompt.fallback: DIALOG' in " + context
                    + " (must be CHAT or SIGN), using " + inherited.fallback());
            fallback = inherited.fallback();
        }

        return new GuiSettings.Prompt(type, fallback);
    }

    // Value helpers

    private static ConfigurationSection group(ConfigurationSection settings,
                                              String name) {
        ConfigurationSection group = settings.getConfigurationSection(name);
        return group != null ? group : new MemoryConfiguration();
    }

    // a key both renderers understand: the renderer's own group wins over the key written straight under 'settings'
    private static <T> T either(ConfigurationSection direct,
                                ConfigurationSection group,
                                String key,
                                T inherited,
                                BiFunction<ConfigurationSection, String, T> read) {
        if (group.isSet(key)) {
            return read.apply(group, key);
        }

        if (direct.isSet(key)) {
            return read.apply(direct, key);
        }

        return inherited;
    }

    // a key that only exists inside its renderer's group
    private static <T> T only(ConfigurationSection group,
                              String key,
                              T inherited,
                              BiFunction<ConfigurationSection, String, T> read) {
        return group.isSet(key) ? read.apply(group, key) : inherited;
    }

    private int clampRows(int rows,
                          String context) {
        int clamped = Math.clamp(rows, 1, 6);

        if (clamped != rows) {
            logger.warning("Invalid 'inventory.rows: " + rows + "' in " + context
                    + " (must be 1-6), using " + clamped);
        }

        return clamped;
    }

    // asked only by a GUI that turns hiding on
    private boolean canHide(String context) {
        if (!canHidePlayerInventory) {
            logger.warning("'inventory.hide-player-inventory' in " + context + " needs PacketEvents, ignoring it");
        }

        return canHidePlayerInventory;
    }

    private int atLeastOne(int value,
                           int replacement,
                           String path,
                           String context) {
        if (value >= 1) {
            return value;
        }

        logger.warning("Invalid '" + path + ": " + value + "' in " + context
                + " (must be 1 or higher), using " + replacement);
        return replacement;
    }

    private static String misplacedHint(String key) {
        boolean inventory = INVENTORY_GROUP_KEYS.contains(key);
        boolean dialog = DIALOG_GROUP_KEYS.contains(key);

        if (inventory && dialog) {
            return " (it belongs inside the 'inventory' or 'dialog' group)";
        }

        if (inventory) {
            return " (it belongs inside the 'inventory' group)";
        }

        return dialog ? " (it belongs inside the 'dialog' group)" : "";
    }
}