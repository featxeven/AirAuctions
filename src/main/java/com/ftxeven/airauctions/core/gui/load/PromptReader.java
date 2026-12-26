package com.ftxeven.airauctions.core.gui.load;

import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.PromptConfig;
import com.ftxeven.airauctions.core.gui.config.SharedConfig;
import com.ftxeven.airauctions.core.gui.prompt.CancelBehavior;
import com.ftxeven.airauctions.core.gui.prompt.PromptType;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

public final class PromptReader {

    private static final Set<String> ROOT_KEYS = Set.of("defaults", "prompts");

    private static final Set<String> CHAT_KEYS = Set.of("on-cancel", "cancel-key", "prompt");
    private static final Set<String> SIGN_KEYS = Set.of("lines");
    private static final Set<String> DIALOG_KEYS = Set.of(
            "on-cancel", "can-close", "title", "body", "input", "buttons"
    );

    private static final Set<String> INPUT_KEYS = Set.of(
            "label", "label-visible", "initial", "max-length", "width", "multiline", "validate"
    );
    private static final Set<String> BUTTON_KEYS = Set.of("label", "tooltip", "width");
    private static final List<String> BUTTONS = List.of(PromptConfig.Dialog.SUBMIT, PromptConfig.Dialog.CANCEL);

    private static final String DEFAULT_CANCEL_KEY = "cancel";
    private static final int FIRST_SIGN_LINE = 1;
    private static final int LAST_SIGN_LINE = 3; // line 0 is reserved for the player's own input

    private final Logger logger;
    private final SharedConfig shared;
    private final AliasExpander aliases;
    private final Sections sections;
    private final DialogReader dialogs;

    public PromptReader(Logger logger,
                        SharedConfig shared) {
        ConfigReader reader = new ConfigReader(logger, shared);

        this.logger = logger;
        this.shared = shared;
        this.aliases = reader.aliases();
        this.sections = reader.sections();
        this.dialogs = new DialogReader(reader);
    }

    public Map<String, PromptConfig.Chat> readChat(ConfigurationSection root) {
        return read(PromptType.CHAT, root, CHAT_KEYS, this::chat);
    }

    public Map<String, PromptConfig.Dialog> readDialog(ConfigurationSection root) {
        return read(PromptType.DIALOG, root, DIALOG_KEYS, this::dialog);
    }

    public Map<String, PromptConfig.Sign> readSign(ConfigurationSection root) {
        return read(PromptType.SIGN, root, SIGN_KEYS, this::sign);
    }

    @FunctionalInterface
    private interface Parser<P extends PromptConfig> {

        @Nullable P read(ConfigurationSection prompt,
                         String label);
    }

    private <P extends PromptConfig> Map<String, P> read(PromptType type,
                                                         ConfigurationSection root,
                                                         Set<String> keys,
                                                         Parser<P> parser) {
        String file = type.file();
        ConfigurationSection defaults = sections.map(root, "defaults", file);
        ConfigurationSection prompts = sections.map(root, "prompts", file);

        sections.warnUnknown(root, ROOT_KEYS, file);
        sections.warnUnknown(defaults, keys, file + " defaults");

        Map<String, P> read = new LinkedHashMap<>();

        if (prompts == null) {
            return read;
        }

        for (String name : prompts.getKeys(false)) {
            ConfigurationSection entry = sections.map(prompts, name, file + " prompts");

            if (entry == null) {
                continue;
            }

            String label = file + " prompt '" + name + "'";

            sections.warnUnknown(entry, keys, label);

            ConfigurationSection merged = defaults != null ? Sections.extend(entry, defaults) : entry;
            P prompt = parser.read(merged, label);

            if (prompt != null) {
                read.put(name, prompt);
            }
        }

        return read;
    }

    // Chat

    private @Nullable PromptConfig.Chat chat(ConfigurationSection sec,
                                             String label) {
        List<String> lines = lines(sec, "prompt", label);

        if (lines.isEmpty()) {
            logger.warning(label + " has no 'prompt', skipping it");
            return null;
        }

        return new PromptConfig.Chat(onCancel(sec, label), sec.getString("cancel-key", DEFAULT_CANCEL_KEY), lines);
    }

    // Sign

    private PromptConfig.Sign sign(ConfigurationSection sec,
                                   String label) {
        Map<Integer, String> lines = new LinkedHashMap<>();
        ConfigurationSection written = sections.map(sec, "lines", label);

        if (written != null) {
            for (String key : written.getKeys(false)) {
                Integer line = signLine(key, label);

                if (line != null) {
                    lines.put(line, aliases.expand(written.getString(key, ""), label + " lines." + key));
                }
            }
        }

        return new PromptConfig.Sign(lines);
    }

    private @Nullable Integer signLine(String raw,
                                       String label) {
        try {
            int line = Integer.parseInt(raw.trim());

            if (line >= FIRST_SIGN_LINE && line <= LAST_SIGN_LINE) {
                return line;
            }

            logger.warning("Sign line " + line + " in " + label + " is out of range ("
                    + FIRST_SIGN_LINE + "-" + LAST_SIGN_LINE + ", line 0 is reserved for player input), skipping");
        } catch (NumberFormatException e) {
            logger.warning("Invalid sign line key '" + raw + "' in " + label + ", expected a number "
                    + FIRST_SIGN_LINE + "-" + LAST_SIGN_LINE);
        }

        return null;
    }

    // Dialog

    private @Nullable PromptConfig.Dialog dialog(ConfigurationSection sec,
                                                 String label) {
        String title = aliases.expand(sec.getString("title", ""), label + " title");

        // the reader only asks whether a dialog can be left, and a prompt always can: Esc or not, there is cancel
        DialogConfig config = dialogs.read(dialogSection(sec, label), settings(title, true), label);

        return config != null
                ? new PromptConfig.Dialog(onCancel(sec, label), config, settings(title, sec.getBoolean("can-close", true)))
                : null;
    }

    // a prompt's dialog is never sent again on its own, and has no pages
    private GuiSettings.Dialog settings(String title,
                                        boolean canClose) {
        GuiSettings.Dialog base = shared.defaults().dialog();

        return new GuiSettings.Dialog(
                title,
                true,
                base.trimLore(),
                canClose,
                GuiSettings.Dialog.AfterAction.NONE,
                base.actionTimeout(),
                -1,
                0
        );
    }

    private ConfigurationSection dialogSection(ConfigurationSection sec,
                                               String label) {
        YamlConfiguration dialog = new YamlConfiguration();
        dialog.set("type", "CONFIRMATION");

        ConfigurationSection body = sections.map(sec, "body", label);

        if (body != null) {
            Sections.replace(dialog, "body", body);
        }

        ConfigurationSection input = only(sections.map(sec, "input", label), INPUT_KEYS, label + " input");
        input.set("type", "TEXT");
        Sections.replace(dialog.createSection("inputs"), PromptConfig.Dialog.VALUE, input);

        ConfigurationSection written = sections.map(sec, "buttons", label);
        ConfigurationSection buttons = dialog.createSection("buttons");

        sections.warnUnknown(written, BUTTONS, label + " buttons");

        for (String name : BUTTONS) {
            ConfigurationSection button = written != null ? sections.map(written, name, label + " buttons") : null;

            Sections.replace(buttons, name, only(button, BUTTON_KEYS, label + " " + name + " button"));
        }

        return dialog;
    }

    // A copy of 'sec' with only the keys a prompt lets you set there. Empty when it isn't written
    private ConfigurationSection only(@Nullable ConfigurationSection sec,
                                      Set<String> allowed,
                                      String label) {
        YamlConfiguration copy = new YamlConfiguration();

        if (sec == null) {
            return copy;
        }

        sections.warnUnknown(sec, allowed, label);

        for (String key : sec.getKeys(false)) {
            if (!allowed.contains(key)) {
                continue;
            }

            ConfigurationSection nested = sec.getConfigurationSection(key);

            if (nested != null) {
                Sections.replace(copy, key, nested);
            } else {
                copy.set(key, sec.get(key));
            }
        }

        return copy;
    }

    // Shared

    private CancelBehavior onCancel(ConfigurationSection sec,
                                    String label) {
        return sections.enumOr(sec, "on-cancel", CancelBehavior.class, CancelBehavior.BACK, "on-cancel", label);
    }

    // A string or a list of lines, aliases expanded. Empty when it isn't written
    private List<String> lines(ConfigurationSection sec,
                               String key,
                               String label) {
        List<String> lines = Sections.lines(sec, key);

        return lines != null ? aliases.expandAll(lines, label + " " + key) : List.of();
    }
}