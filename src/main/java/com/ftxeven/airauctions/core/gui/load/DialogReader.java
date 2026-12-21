package com.ftxeven.airauctions.core.gui.load;

import com.ftxeven.airauctions.core.gui.config.*;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Body;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.BodyType;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.ControlType;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Input;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Validate;
import com.ftxeven.airauctions.core.gui.config.Props.Schema;
import com.ftxeven.airauctions.core.gui.config.Schemas.BodyFields;
import com.ftxeven.airauctions.core.gui.config.Schemas.ButtonFields;
import com.ftxeven.airauctions.core.gui.config.Schemas.InputFields;
import com.ftxeven.airauctions.core.gui.config.Schemas.ItemFields;
import com.ftxeven.airauctions.core.gui.config.SharedConfig.TemplateKind;
import com.ftxeven.airauctions.core.gui.render.Lines;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// reads the 'dialog' section of a GUI
public final class DialogReader {

    private static final Pattern INPUT_REFERENCE = Pattern.compile("%input_([A-Za-z0-9_.-]+)%");
    private static final Pattern FORMAT_ARGUMENT = Pattern.compile("%s");
    private static final Pattern LEAVES = Pattern.compile("^\\[\\s*(close|open|back)\\s*]", Pattern.CASE_INSENSITIVE);
    // spaces inside the brackets run too, so they have to be checked too
    private static final Pattern CONSOLE = Pattern.compile("\\[\\s*console\\s*]", Pattern.CASE_INSENSITIVE);

    private final ConfigReader reader;

    public DialogReader(ConfigReader reader) {
        this.reader = reader;
    }

    // null when the dialog can't be loaded, after saying why
    public @Nullable DialogConfig read(ConfigurationSection sec, GuiSettings.Dialog settings, String context) {
        return new Load(settings, context + " dialog").read(sec);
    }

    // Helpers

    private static boolean mentionsInput(String text) {
        return INPUT_REFERENCE.matcher(text).find();
    }

    // typed text reaches a console command unchecked unless the input is validated whatever tier is showing
    private static boolean validated(Input input) {
        return input.tiered().variants().stream().allMatch(shape -> {
            Validate validate = shape.get(InputFields.VALIDATE);

            return validate != null
                    && (validate.number() != null
                    || validate.pattern() != null && DialogConfig.literal(validate.pattern()));
        });
    }

    private static boolean leaves(Tiered button) {
        return button.variants().stream()
                .flatMap(shape -> shape.get(ButtonFields.ACTIONS, List.<String>of()).stream())
                .anyMatch(line -> LEAVES.matcher(Lines.strip(line.trim()).trim()).find());
    }

    private final class Load {

        private final GuiSettings.Dialog settings;
        private final String context;
        private final int baseline = reader.errors();

        private Load(GuiSettings.Dialog settings,
                     String context) {
            this.settings = settings;
            this.context = context;
        }

        private @Nullable DialogConfig read(ConfigurationSection sec) {
            ConfigurationSection dialog = reader.extend(sec, TemplateKind.DIALOG, context);

            reader.sections().warnUnknown(dialog, DialogConfig.KEYS, context);

            DialogConfig.Type type = readType(dialog, DialogConfig.Type.class, context);

            if (type == null) {
                return null;
            }

            Map<String, Body> body = readNamed(dialog, "body", this::readBody);
            Map<String, Input> inputs = readNamed(dialog, "inputs", this::readInput);
            Map<String, Tiered> buttons = readNamed(dialog, "buttons",
                    (entry, name) -> readButton(entry, context + " button '" + name + "'", false));
            Tiered exit = readExit(dialog, type);

            checkButtonCount(type, buttons);
            checkTexts(body, inputs, buttons, exit);
            checkElevated(inputs, buttons, exit);
            checkEscape(buttons, exit);

            return reader.errors() > baseline
                    ? null
                    : new DialogConfig(type, readColumns(dialog), body, inputs, buttons, exit);
        }

        // Shape

        private <E extends Enum<E>> @Nullable E readType(ConfigurationSection sec,
                                                         Class<E> type,
                                                         String label) {
            String raw = sec.getString("type");
            E value = Sections.enumValue(raw, type);

            if (value == null) {
                reader.fail(label + (raw == null ? " has no 'type'" : " has an invalid 'type: " + raw + "'")
                        + ", expected one of " + Arrays.toString(type.getEnumConstants()));
            }

            return value;
        }

        private int readColumns(ConfigurationSection dialog) {
            if (!dialog.isSet("columns")) {
                return DialogConfig.DEFAULT_COLUMNS;
            }

            int columns = dialog.getInt("columns");

            if (columns >= 1) {
                return columns;
            }

            reader.warn("Invalid 'columns: " + columns + "' in " + context
                    + " (must be 1 or higher), using " + DialogConfig.DEFAULT_COLUMNS);
            return DialogConfig.DEFAULT_COLUMNS;
        }

        // 'body', 'inputs' and 'buttons': a map of named entries, each of them a map
        private <T> Map<String, T> readNamed(ConfigurationSection dialog,
                                             String key,
                                             BiFunction<ConfigurationSection, String, T> read) {
            Map<String, T> entries = new LinkedHashMap<>();
            ConfigurationSection sec = dialog.getConfigurationSection(key);

            if (sec == null) {
                if (dialog.isSet(key)) {
                    reader.fail(context + ": '" + key + "' must be a map of named entries");
                }

                return entries;
            }

            for (String name : sec.getKeys(false)) {
                ConfigurationSection entry = sec.getConfigurationSection(name);

                if (entry == null) {
                    reader.fail(context + ": '" + key + "." + name + "' must be a map, not a plain value");
                    continue;
                }

                T value = read.apply(entry, name);

                if (value != null) {
                    entries.put(name, value);
                }
            }

            return entries;
        }

        // Entries

        private @Nullable Body readBody(ConfigurationSection entry,
                                        String name) {
            String label = context + " body '" + name + "'";
            ConfigurationSection resolved = reader.extend(entry, TemplateKind.BODY, label);
            BodyType type = readType(resolved, BodyType.class, label);

            if (type == null) {
                return null;
            }

            Schema schema = type == BodyType.TEXT ? BodyFields.TEXT_SCHEMA : BodyFields.ITEM_SCHEMA;

            reader.sections().warnUnknown(resolved, schema.keys(), label);

            Tiered tiered = reader.tiered(resolved, TemplateKind.BODY, schema, label);

            if (type == BodyType.TEXT && tiered.base().get(BodyFields.TEXT) == null) {
                reader.fail(label + " is a TEXT entry without 'text'");
            }

            if (type == BodyType.ITEM
                    && tiered.base().get(ItemFields.MATERIAL) == null
                    && tiered.base().get(BodyFields.SOURCE) == null) {
                reader.fail(label + " is an ITEM entry without 'material' or 'source'");
            }

            return new Body(type, tiered);
        }

        private @Nullable Input readInput(ConfigurationSection entry,
                                          String name) {
            String label = context + " input '" + name + "'";
            ConfigurationSection resolved = reader.extend(entry, TemplateKind.INPUT, label);

            reader.sections().warnUnknown(resolved, InputFields.SCHEMA.keys(), label);

            ControlType type = readType(resolved, ControlType.class, label);

            if (type == null) {
                return null;
            }

            Tiered tiered = reader.tiered(resolved, TemplateKind.INPUT, InputFields.SCHEMA, label);

            if (tiered.base().get(InputFields.LABEL) == null) {
                reader.fail(label + " has no 'label'");
            }

            for (Props shape : tiered.variants()) {
                checkControl(type, shape, label);
            }

            return new Input(type, tiered);
        }

        private Tiered readButton(ConfigurationSection entry,
                                  String label,
                                  boolean exit) {
            ConfigurationSection resolved = reader.extend(entry, TemplateKind.BUTTON, label);
            Schema schema = exit ? ButtonFields.EXIT : ButtonFields.SCHEMA;

            reader.sections().warnUnknown(resolved, schema.keys(), label);

            Tiered tiered = reader.tiered(resolved, TemplateKind.BUTTON, schema, label);

            checkButton(tiered, label);

            return tiered;
        }

        private @Nullable Tiered readExit(ConfigurationSection dialog,
                                          DialogConfig.Type type) {
            if (!dialog.isSet("exit")) {
                return null;
            }

            ConfigurationSection sec = dialog.getConfigurationSection("exit");

            if (sec == null) {
                reader.fail(context + ": 'exit' must be a map");
                return null;
            }

            if (type != DialogConfig.Type.MULTI_ACTION) {
                reader.warn(context + ": 'exit' only exists on a MULTI_ACTION dialog, ignoring it");
                return null;
            }

            return readButton(sec, context + " exit button", true);
        }

        // Checks that hold whichever tier wins

        private void checkControl(ControlType type, Props shape, String label) {
            switch (type) {
                case SELECT -> checkSelect(shape, label);
                case SLIDER -> checkSlider(shape, label);
                case TEXT, BOOLEAN -> {
                }
            }
        }

        private void checkSelect(Props shape,
                                 String label) {
            Map<String, String> options = shape.get(InputFields.OPTIONS);

            if (options == null || options.isEmpty()) {
                reader.fail(label + " is a SELECT without 'options'");
                return;
            }

            String initial = shape.get(InputFields.INITIAL);

            if (initial != null && DialogConfig.literal(initial) && !options.containsKey(initial)) {
                reader.fail(label + " has 'initial: " + initial + "', which is not one of its options");
            }
        }

        private void checkSlider(Props shape, String label) {
            String minText = shape.get(InputFields.MIN);
            String maxText = shape.get(InputFields.MAX);

            if (minText == null || maxText == null) {
                reader.fail(label + " is a SLIDER without 'min' and 'max'");
                return;
            }

            Double min = DialogConfig.number(minText);
            Double max = DialogConfig.number(maxText);

            if (min != null && max != null && max < min) {
                reader.fail(label + " has a 'max' lower than its 'min'");
            }

            Double step = DialogConfig.number(shape.get(InputFields.STEP));

            if (step != null && step <= 0) {
                reader.warn(label + " has a 'step' that isn't a positive number, it will be ignored");
            }

            String format = shape.get(InputFields.LABEL_FORMAT);

            if (format != null && FORMAT_ARGUMENT.matcher(format.replace("%%", "")).results().count() != 2) {
                reader.fail(label + " has a 'label-format' that doesn't have exactly two '%s' (the label, then the value)");
            }
        }

        private void checkButton(Tiered button,
                                 String label) {
            if (button.base().get(ButtonFields.LABEL) == null) {
                reader.fail(label + " has no 'label'");
            }

            for (Props shape : button.variants()) {
                List<String> actions = shape.get(ButtonFields.ACTIONS);
                long clientSide = Stream.of(
                        shape.get(ButtonFields.URL), shape.get(ButtonFields.COPY), shape.get(ButtonFields.SUGGEST)
                ).filter(Objects::nonNull).count();

                if (clientSide + (actions != null && !actions.isEmpty() ? 1 : 0) > 1) {
                    reader.fail(label + " uses more than one of 'actions', 'url', 'copy' and 'suggest'");
                }

                if (clientSide == 0) {
                    continue;
                }

                // the client carries these out, so the server never hears about the click
                if (shape.is(ButtonFields.VALIDATE)) {
                    reader.fail(label + " has 'validate', which a 'url', 'copy' or 'suggest' button can't use");
                }

                if (shape.get(ButtonFields.COOLDOWN) != null || shape.get(ButtonFields.COOLDOWN_MESSAGE) != null) {
                    reader.fail(label + " has a cooldown, which a 'url', 'copy' or 'suggest' button can't use");
                }

                List<String> texts = new ArrayList<>();
                shape.texts(texts::add);

                if (texts.stream().anyMatch(DialogReader::mentionsInput)) {
                    reader.fail(label + " has an '%input_<key>%' placeholder, which a 'url', 'copy' or 'suggest' button can't use");
                }
            }
        }

        // Whole dialog

        private void checkButtonCount(DialogConfig.Type type,
                                      Map<String, Tiered> buttons) {
            long shown = buttons.values().stream().filter(button -> !button.base().is(ButtonFields.HIDDEN)).count();

            switch (type) {
                case NOTICE -> {
                    if (shown != 1) {
                        reader.fail(context + " is a NOTICE and needs exactly one button, it has " + shown);
                    }
                }
                case CONFIRMATION -> {
                    if (shown != 2) {
                        reader.fail(context + " is a CONFIRMATION and needs exactly two buttons, it has " + shown);
                    }
                }
                case MULTI_ACTION -> {
                    if (shown < 1) {
                        reader.fail(context + " is a MULTI_ACTION and needs at least one button");
                    }
                }
            }
        }

        // Every '%input_<key>%' needs an input, and an input is what those are made of: its own fields can't use them.
        private void checkTexts(Map<String, Body> body,
                                Map<String, Input> inputs,
                                Map<String, Tiered> buttons,
                                @Nullable Tiered exit) {
            Set<String> referenced = new LinkedHashSet<>();
            Consumer<String> collect = text -> {
                Matcher matcher = INPUT_REFERENCE.matcher(text);

                while (matcher.find()) {
                    referenced.add(matcher.group(1));
                }
            };

            body.values().forEach(entry -> entry.tiered().texts(true, collect));
            inputs.values().forEach(entry -> entry.tiered().texts(true, collect));
            buttons.values().forEach(entry -> entry.texts(true, collect));

            if (exit != null) {
                exit.texts(true, collect);
            }

            for (String key : referenced) {
                if (!inputs.containsKey(key)) {
                    reader.fail(context + " uses '%input_" + key + "%' but has no input named '" + key + "'");
                }
            }

            inputs.forEach((name, input) -> {
                List<String> own = new ArrayList<>();
                input.tiered().texts(false, own::add);

                if (own.stream().anyMatch(DialogReader::mentionsInput)) {
                    reader.fail(context + " input '" + name + "' uses an '%input_<key>%' placeholder in its own fields");
                }
            });
        }

        // Typed text is data, never configuration. The one place it needs care is a command run with elevated
        // rights, so it may only get there through an input and a button that both check it.
        private void checkElevated(Map<String, Input> inputs,
                                   Map<String, Tiered> buttons,
                                   @Nullable Tiered exit) {
            buttons.forEach((name, button) -> checkElevated(button, inputs, context + " button '" + name + "'"));

            if (exit != null) {
                checkElevated(exit, inputs, context + " exit button");
            }
        }

        private void checkElevated(Tiered button,
                                   Map<String, Input> inputs,
                                   String label) {
            for (Props shape : button.variants()) {
                for (String line : shape.get(ButtonFields.ACTIONS, List.<String>of())) {
                    if (!CONSOLE.matcher(line).find()) {
                        continue;
                    }

                    Matcher references = INPUT_REFERENCE.matcher(line);

                    while (references.find()) {
                        String key = references.group(1);
                        Input input = inputs.get(key);

                        if (input != null
                                && input.type() == ControlType.TEXT
                                && !(shape.is(ButtonFields.VALIDATE) && validated(input))) {
                            reader.fail(label + " passes the text of input '" + key + "' to the console: the button needs "
                                    + "'validate: true' and the input a 'validate.number' or a literal 'validate.pattern'");
                        }
                    }
                }
            }
        }

        // Without Esc, the player needs something on screen that leaves the dialog.
        private void checkEscape(Map<String, Tiered> buttons, @Nullable Tiered exit) {
            if (settings.canClose()
                    || settings.afterAction() == GuiSettings.Dialog.AfterAction.CLOSE
                    || exit != null
                    || buttons.values().stream().anyMatch(DialogReader::leaves)) {
                return;
            }

            reader.warn(context + " can't be closed with Esc (dialog.can-close is false) and has no way out: "
                    + "add an 'exit' button, a button that runs [close], [open] or [back], or set dialog.after-action: CLOSE");
        }
    }
}