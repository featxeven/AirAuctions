package com.ftxeven.airauctions.core.gui.config;

import com.ftxeven.airauctions.core.config.SectionValues;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Multiline;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.NumberKind;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Validate;
import com.ftxeven.airauctions.core.gui.config.ItemConfig.ClickType;
import com.ftxeven.airauctions.core.gui.config.Props.Field;
import com.ftxeven.airauctions.core.gui.config.Props.Schema;
import com.ftxeven.airauctions.core.gui.config.SharedConfig.TemplateKind;
import com.ftxeven.airauctions.core.gui.load.ConfigReader;
import com.ftxeven.airauctions.core.gui.load.Sections;
import com.ftxeven.airauctions.core.gui.render.MaterialResolver;
import net.kyori.adventure.key.Key;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// every configurable field of an item, a dialog body entry, a canvas layer, an input and a button, declared once.
// A field says its key, its type and how it is read
public final class Schemas {

    private Schemas() {
    }

    public static final class ItemFields {

        public static final Field<String> MATERIAL = Field.alias("material");
        public static final Field<String> DISPLAY_NAME = Field.alias("display-name");
        public static final Field<List<String>> LORE = Field.lines("lore");
        public static final Field<Integer> AMOUNT = Field.integer("amount");
        public static final Field<Boolean> GLOW = Field.bool("glow");
        public static final Field<Boolean> HIDE_TOOLTIP = Field.bool("hide-tooltip");
        public static final Field<Boolean> UNBREAKABLE = Field.bool("unbreakable");
        public static final Field<String> CUSTOM_MODEL_DATA = Field.text("custom-model-data");
        public static final Field<String> ITEM_MODEL = Field.text("item-model");
        public static final Field<String> TOOLTIP_STYLE = Field.text("tooltip-style");
        public static final Field<List<String>> ITEM_FLAGS = Field.list("item-flags");
        public static final Field<List<String>> ENCHANTS = Field.list("enchants");
        public static final Field<Integer> DAMAGE = Field.integer("damage");
        public static final Field<String> LEATHER_COLOR = Field.text("leather-color");
        public static final Field<String> POTION_COLOR = Field.text("potion-color");
        public static final Field<Double> COOLDOWN = Field.decimal("cooldown");
        public static final Field<String> COOLDOWN_MESSAGE = Field.alias("cooldown-message");
        public static final Field<Map<ClickType, List<String>>> ACTIONS = Field.custom("actions", ItemFields::actions);
        public static final Field<ItemConfig.Animation> ANIMATION = Field.custom("animation", ItemFields::animation);

        // What an item looks like, without what clicking it does: a dialog body item is built from this.
        public static final Schema APPEARANCE = Schema.of(
                MATERIAL,
                DISPLAY_NAME,
                LORE,
                AMOUNT,
                GLOW,
                HIDE_TOOLTIP,
                UNBREAKABLE,
                CUSTOM_MODEL_DATA,
                ITEM_MODEL,
                TOOLTIP_STYLE,
                ITEM_FLAGS,
                ENCHANTS,
                DAMAGE,
                LEATHER_COLOR,
                POTION_COLOR);

        public static final Schema SCHEMA = APPEARANCE.plus(COOLDOWN, COOLDOWN_MESSAGE, ACTIONS, ANIMATION);

        // every key 'actions' understands
        private static final Set<String> CLICK_KEYS = Stream.concat(
                        Stream.of("any"),
                        Arrays.stream(ClickType.values())
                                .flatMap(type -> Stream.of(type.key(), type.group()))
                                .filter(Objects::nonNull))
                .collect(Collectors.toUnmodifiableSet());

        private ItemFields() {
        }

        private static @Nullable Map<ClickType, List<String>> actions(ConfigReader reader,
                                                                      ConfigurationSection sec,
                                                                      String key,
                                                                      String label) {
            ConfigurationSection block = sec.getConfigurationSection(key);

            if (block == null) {
                return null;
            }

            reader.sections().warnUnknown(block, CLICK_KEYS, label + " actions");

            Map<String, List<String>> raw = new LinkedHashMap<>();

            for (String click : block.getKeys(false)) {
                raw.put(click, reader.aliases().expandAll(block.getStringList(click), label + " actions." + click));
            }

            // A click's own key wins, then its group ('shift'), then 'any'.
            Map<ClickType, List<String>> actions = new EnumMap<>(ClickType.class);

            for (ClickType type : ClickType.values()) {
                List<String> lines = raw.get(type.key());

                if (lines == null && type.group() != null) {
                    lines = raw.get(type.group());
                }

                if (lines == null) {
                    lines = raw.get("any");
                }

                if (lines != null) {
                    actions.put(type, lines);
                }
            }

            return Collections.unmodifiableMap(actions);
        }

        private static @Nullable ItemConfig.Animation animation(ConfigReader reader,
                                                                ConfigurationSection sec,
                                                                String key,
                                                                String label) {
            ConfigurationSection block = sec.getConfigurationSection(key);

            if (block == null) {
                return null;
            }

            reader.sections().warnUnknown(block, Set.of("interval", "loop", "frames"), label + " animation");

            List<Props> frames = SectionValues.parseAll(block.getMapList("frames"), (entry, index) -> {
                String where = label + " animation frame #" + index;
                ConfigurationSection frame = reader.extend(entry, TemplateKind.ITEM, where);

                reader.sections().warnUnknown(frame, SCHEMA.nestedKeys("priority"), where);
                return reader.props(frame, SCHEMA, where);
            });

            if (frames.isEmpty()) {
                reader.warn("Animation in " + label + " has no frames, it will be ignored");
            }

            return new ItemConfig.Animation(
                    Math.max(1, block.getInt("interval", 10)),
                    block.getBoolean("loop", true),
                    frames
            );
        }
    }

    public static final class BodyFields {

        public static final Field<List<String>> TEXT = Field.lines("text");
        public static final Field<Integer> WIDTH = Field.ranged("width", 1, 1024);
        public static final Field<Integer> ITEM_WIDTH = Field.ranged("width", 1, 256);
        public static final Field<Integer> HEIGHT = Field.ranged("height", 1, 256);
        public static final Field<DialogConfig.Description> DESCRIPTION = Field.custom("description", BodyFields::description);
        public static final Field<Boolean> SHOW_DECORATIONS = Field.bool("show-decorations");
        public static final Field<Boolean> HIDDEN = Field.bool("hidden");
        // a count of copies, or '[columns, rows]'
        public static final Field<List<String>> REPEAT = Field.numbers("repeat", 1, 2);
        // a list the screen holds, each copy taking the entry of its number. An ITEM entry starts from its item
        // instead of a 'material', buttons and canvas layers take its click, hover and placeholders
        public static final Field<String> SOURCE = Field.text("source");
        // '[width, height]' of a canvas, or of a layer on one
        public static final Field<List<String>> SIZE = Field.numbers("size", 2, 2);
        // the resource pack's font that a canvas, or a layer on one, draws with
        public static final Field<Key> FONT = Field.font("font");

        public static final Schema TEXT_SCHEMA = Schema.of(TEXT, WIDTH, HIDDEN, REPEAT, SOURCE).typed();
        public static final Schema ITEM_SCHEMA = ItemFields.APPEARANCE
                .plus(ITEM_WIDTH, HEIGHT, DESCRIPTION, SHOW_DECORATIONS, HIDDEN, REPEAT, SOURCE)
                .typed();
        public static final Schema CANVAS_SCHEMA = new Schema(
                List.of(SIZE, FONT, HIDDEN), Set.of("template", "priority", "type", "layers"));

        // what a body template may hold: any kind of entry can start from it
        public static final Set<String> KEYS = Stream.of(TEXT_SCHEMA, ITEM_SCHEMA, CANVAS_SCHEMA)
                .flatMap(schema -> schema.keys().stream())
                .collect(Collectors.toUnmodifiableSet());

        private BodyFields() {
        }

        private static @Nullable DialogConfig.Description description(ConfigReader reader,
                                                                      ConfigurationSection sec,
                                                                      String key,
                                                                      String label) {
            ConfigurationSection block = sec.getConfigurationSection(key);

            if (block == null) {
                return null;
            }

            String where = label + " description";
            reader.sections().warnUnknown(block, Set.of("text", "width"), where);

            return new DialogConfig.Description(
                    block.isSet("text")
                            ? reader.aliases().expandAll(Sections.lines(block, "text"), where + " text")
                            : null,
                    reader.range(block, "width", 1, 1024, where)
            );
        }
    }

    // one layer of a CANVAS. What it shares with body entries, buttons and items is declared there
    public static final class LayerFields {

        public static final Field<List<String>> AT = Field.numbers("at", 2, 2);
        // the character(s) of an image in the layer's font
        public static final Field<String> GLYPH = Field.alias("glyph");
        public static final Field<DialogConfig.Align> ALIGN = Field.custom("align", (reader, sec, key, label) ->
                reader.sections().enumOr(sec, key, DialogConfig.Align.class, DialogConfig.Align.LEFT, key, label));
        public static final Field<List<String>> GAP = Field.numbers("gap", 1, 2);
        // draws the item of the entry the layer is about ('source' on it or around it), its own item keys on top
        public static final Field<Boolean> SOURCE_ITEM = Field.bool("source-item");

        public static final Schema SCHEMA = new Schema(List.of(
                AT,
                BodyFields.SIZE,
                GLYPH,
                BodyFields.TEXT,
                ALIGN,
                BodyFields.FONT,
                BodyFields.REPEAT,
                GAP,
                SOURCE_ITEM,
                BodyFields.SOURCE,
                ButtonFields.TOOLTIP,
                ButtonFields.ACTIONS,
                ButtonFields.COOLDOWN,
                ButtonFields.COOLDOWN_MESSAGE,
                ButtonFields.HIDDEN
        ), Set.of("template", "priority", "layers"))
                .plus(ItemFields.APPEARANCE.fields().toArray(Field<?>[]::new));

        private LayerFields() {
        }

        // whether the layer shows a real item
        public static boolean drawsItem(Props props) {
            return props.is(SOURCE_ITEM)
                    || props.get(ItemFields.MATERIAL) != null
                    || props.get(ItemFields.ITEM_MODEL) != null;
        }

        // whether the item has a name or lore of its own, which makes the layer answer the mouse
        public static boolean describesItem(Props props) {
            return drawsItem(props) && !props.is(ItemFields.HIDE_TOOLTIP)
                    && (props.get(ItemFields.DISPLAY_NAME) != null || props.get(ItemFields.LORE) != null);
        }

        // whether 'item-model' or 'material' say on load what the item looks like. Every head shares one model
        public static boolean namesModel(Props props) {
            String model = props.get(ItemFields.ITEM_MODEL);

            if (model != null) {
                return DialogConfig.literal(model);
            }

            String material = props.get(ItemFields.MATERIAL);

            return material != null && (MaterialResolver.isHead(material) || DialogConfig.literal(material));
        }
    }

    public static final class InputFields {

        public static final Field<String> LABEL = Field.alias("label");
        public static final Field<Boolean> LABEL_VISIBLE = Field.bool("label-visible");
        public static final Field<Integer> WIDTH = Field.ranged("width", 1, 1024);
        public static final Field<String> INITIAL = Field.text("initial");
        public static final Field<Integer> MAX_LENGTH = Field.ranged("max-length", 1, Integer.MAX_VALUE);
        public static final Field<Multiline> MULTILINE = Field.custom("multiline", InputFields::multiline);
        public static final Field<Validate> VALIDATE = Field.custom("validate", InputFields::validate);
        public static final Field<String> ON_TRUE = Field.text("on-true");
        public static final Field<String> ON_FALSE = Field.text("on-false");
        public static final Field<Map<String, String>> OPTIONS = Field.custom("options", InputFields::options);
        public static final Field<String> MIN = Field.text("min");
        public static final Field<String> MAX = Field.text("max");
        public static final Field<String> STEP = Field.text("step");
        public static final Field<String> LABEL_FORMAT = Field.alias("label-format");
        public static final Field<Boolean> HIDDEN = Field.bool("hidden");

        public static final Schema SCHEMA = Schema.of(
                LABEL,
                LABEL_VISIBLE,
                WIDTH,
                INITIAL,
                MAX_LENGTH,
                MULTILINE,
                VALIDATE,
                ON_TRUE,
                ON_FALSE,
                OPTIONS,
                MIN,
                MAX,
                STEP,
                LABEL_FORMAT,
                HIDDEN
        ).typed();

        private InputFields() {
        }

        private static @Nullable Multiline multiline(ConfigReader reader,
                                                     ConfigurationSection sec,
                                                     String key,
                                                     String label) {
            ConfigurationSection block = sec.getConfigurationSection(key);

            if (block == null) {
                return null;
            }

            String where = label + " multiline";
            reader.sections().warnUnknown(block, Set.of("max-lines", "height"), where);

            return new Multiline(
                    reader.range(block, "max-lines", 1, Integer.MAX_VALUE, where),
                    reader.range(block, "height", 1, 512, where)
            );
        }

        private static @Nullable Map<String, String> options(ConfigReader reader,
                                                             ConfigurationSection sec,
                                                             String key,
                                                             String label) {
            ConfigurationSection block = sec.getConfigurationSection(key);

            if (block == null) {
                return null;
            }

            Map<String, String> options = new LinkedHashMap<>();

            for (String id : block.getKeys(false)) {
                options.put(id, reader.aliases().expand(block.getString(id, ""), label + " option '" + id + "'"));
            }

            return options;
        }

        private static @Nullable Validate validate(ConfigReader reader,
                                                   ConfigurationSection sec,
                                                   String key,
                                                   String label) {
            ConfigurationSection block = sec.getConfigurationSection(key);

            if (block == null) {
                return null;
            }

            String where = label + " validate";
            reader.sections().warnUnknown(block, Set.of("required", "pattern", "number", "min", "max", "error"), where);

            NumberKind number = null;

            if (block.isSet("number")) {
                number = Sections.enumValue(block.getString("number"), NumberKind.class);

                if (number == null) {
                    reader.fail(where + " has an invalid 'number: " + block.getString("number")
                            + "', expected INTEGER or DOUBLE");
                }
            }

            String min = block.getString("min");
            String max = block.getString("max");
            String pattern = block.getString("pattern");

            if ((min != null || max != null) && number == null) {
                reader.fail(where + " has 'min' or 'max' without 'number'");
            }

            if (pattern != null && DialogConfig.literal(pattern)) {
                try {
                    Pattern.compile(pattern);
                } catch (PatternSyntaxException e) {
                    reader.fail(where + " has an invalid 'pattern': " + e.getDescription());
                }
            }

            String error = block.isSet("error")
                    ? reader.aliases().expand(block.getString("error", ""), where + " error")
                    : null;

            if (error == null) {
                reader.fail(where + " needs an 'error' message");
            }

            return new Validate(block.getBoolean("required", false), pattern, number, min, max, error != null ? error : "");
        }
    }

    public static final class ButtonFields {

        public static final Field<String> LABEL = Field.alias("label");
        public static final Field<List<String>> TOOLTIP = Field.lines("tooltip");
        public static final Field<Integer> WIDTH = Field.ranged("width", 1, 1024);
        public static final Field<List<String>> ACTIONS = Field.custom("actions", ButtonFields::actions);
        public static final Field<String> URL = Field.text("url");
        public static final Field<String> COPY = Field.text("copy");
        public static final Field<String> SUGGEST = Field.text("suggest");
        public static final Field<Boolean> VALIDATE = Field.bool("validate");
        public static final Field<Double> COOLDOWN = Field.decimal("cooldown");
        public static final Field<String> COOLDOWN_MESSAGE = Field.alias("cooldown-message");
        public static final Field<Boolean> HIDDEN = Field.bool("hidden");

        public static final Schema SCHEMA = Schema.of(
                LABEL,
                TOOLTIP,
                WIDTH,
                ACTIONS,
                URL,
                COPY,
                SUGGEST,
                VALIDATE,
                COOLDOWN,
                COOLDOWN_MESSAGE,
                HIDDEN,
                BodyFields.REPEAT,
                BodyFields.SOURCE
        );

        // the footer button only leaves the dialog: the client carries out nothing for it, it has no cooldown, and
        // there is only one of it
        public static final Schema EXIT = SCHEMA.minus(
                "cooldown", "cooldown-message", "url", "copy", "suggest", "repeat", "source");

        private ButtonFields() {
        }

        // a plain list: a button has a single click
        private static @Nullable List<String> actions(ConfigReader reader,
                                                      ConfigurationSection sec,
                                                      String key,
                                                      String label) {
            if (sec.isConfigurationSection(key)) {
                reader.fail(label + ": 'actions' is a plain list in a dialog, click keys like 'left' or 'any' don't exist");
                return null;
            }

            return reader.aliases().expandAll(sec.getStringList(key), label + " actions");
        }
    }
}