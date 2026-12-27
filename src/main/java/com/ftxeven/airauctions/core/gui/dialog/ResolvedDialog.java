package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.config.Schemas.ItemFields;
import com.ftxeven.airauctions.core.gui.config.Schemas.LayerFields;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import com.ftxeven.airauctions.core.gui.render.Items;
import io.papermc.paper.dialog.DialogResponseView;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// A dialog as it stands at one moment: what is shown (priority and hidden settled, placeholders and input values
// worked out) and the rules each input applies to whatever comes back for it
public record ResolvedDialog(String guiId,
                             DialogConfig.Type type,
                             int columns,
                             String title,
                             boolean canClose,
                             GuiSettings.Dialog.AfterAction afterAction,
                             boolean trimLore,
                             long openTick,
                             List<Body> body,
                             List<Input> inputs,
                             List<Button> buttons,
                             @Nullable Button exit,
                             Map<String, String> values,
                             Map<String, String> placeholders,
                             Map<String, String> display,
                             Function<String, String> flagResolver
) {
    // how an input's value is read by conditions, actions and text: '%input_<key>%'.
    public static final String INPUT_PREFIX = "input_";

    public ResolvedDialog {
        body = List.copyOf(body);
        inputs = List.copyOf(inputs);
        buttons = List.copyOf(buttons);
        values = frozen(values);
        placeholders = frozen(placeholders);
        display = frozen(display);
    }

    private static Map<String, String> frozen(Map<String, String> map) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    // 'display' with the placeholders of one copy on top
    public Map<String, String> display(Map<String, String> vars) {
        if (vars.isEmpty()) {
            return display;
        }

        Map<String, String> merged = new HashMap<>(display);
        merged.putAll(vars);

        return merged;
    }

    // Whether the dialog can be sent again on its own. The client only takes a whole dialog and says nothing of what
    // it does with it, so there has to be nothing typed to lose, no button that opens a screen over it, and no way to
    // leave it that the server doesn't hear of
    public boolean resendable() {
        return afterAction == GuiSettings.Dialog.AfterAction.NONE
                && inputs.isEmpty()
                && (!canClose || type == DialogConfig.Type.MULTI_ACTION && exit != null)
                && buttons.stream().allMatch(button -> button.url() == null && button.suggest() == null);
    }

    // The button or canvas layer a click came from, or null when it is not shown right now
    public @Nullable Click click(String id) {
        return Stream.concat(
                        Stream.concat(buttons.stream(), Stream.ofNullable(exit)),
                        body.stream().flatMap(Body::clicks))
                .filter(click -> click.id().equals(id))
                .findFirst()
                .orElse(null);
    }

    // What the client answered, as the value each input of this dialog now holds, by key
    public @Nullable Map<String, String> read(@Nullable DialogResponseView response) {
        Map<String, String> read = new LinkedHashMap<>();

        for (Input input : inputs) {
            String value = response != null ? input.answer(response) : null;

            if (value == null) {
                return null;
            }

            read.put(input.key(), value);
        }

        return read;
    }

    // the error line of every drawn text input whose value in 'values' its validation refuses, by input key
    public Map<String, String> errors(Map<String, String> values) {
        Map<String, String> errors = new LinkedHashMap<>();

        for (Input input : inputs) {
            if (input instanceof Input.Text text
                    && text.validation() != null
                    && !text.validation().accepts(values.getOrDefault(text.key(), ""))) {
                errors.put(text.key(), text.validation().message(text.key()));
            }
        }

        return errors;
    }

    // Clicks

    // what a click on the dialog runs: a footer button's, or a canvas layer's
    public sealed interface Click {

        String id();

        String name();

        List<String> actions();

        double cooldown();

        @Nullable String cooldownMessage();

        // the placeholders of its own copy, on top of the dialog's
        Map<String, String> vars();

        // the screen entry a click is about: taken by its own 'source', or by that of what it is inside
        @Nullable Sourced about();

        default boolean validate() {
            return false;
        }

        // whether its actions may read what the inputs hold
        default boolean readsInputs() {
            return false;
        }

        // the screen entry it stands for, when it stands for one that can be told apart
        default @Nullable String entryId() {
            return about() != null ? about().entry().entryId() : null;
        }

        // what answers the '=flag' prefixes of its actions, 'dialogs' being what the rest of the dialog answers to
        default Function<String, String> flags(Function<String, String> dialogs) {
            return about() != null ? about().entry().flags() : dialogs;
        }
    }

    // Body

    public sealed interface Body {

        String name();

        // what can be clicked inside the entry itself
        default Stream<Click> clicks() {
            return Stream.empty();
        }

        record Text(String name,
                    List<String> lines,
                    int width,
                    Map<String, String> vars
        ) implements Body {
        }

        // 'sourced' is the screen entry whose item this one starts from
        record Item(String name,
                    Props fields,
                    @Nullable Description description,
                    boolean showDecorations,
                    boolean showTooltip,
                    int width,
                    int height,
                    Map<String, String> vars,
                    @Nullable Sourced sourced
        ) implements Body {
        }

        // 'layers' are in the order they are painted
        record Canvas(String name,
                      int width,
                      int height,
                      Key font,
                      List<Layer> layers
        ) implements Body {
            public Canvas {
                layers = List.copyOf(layers);
            }

            @Override
            public Stream<Click> clicks() {
                return layers.stream()
                        .filter(layer -> !layer.actions().isEmpty())
                        .map(Click.class::cast);
            }
        }

        record Description(List<String> lines,
                           int width
        ) {
        }
    }

    // what an element with 'source' stands for: the screen's entry, as it was just resolved
    public record Sourced(RenderEntry entry,
                          Items.Resolved resolved
    ) {
    }

    // the real item of a layer: the keys that say its look, and which body under the canvas draws it
    public record Icon(Props look,
                       int body
    ) {
    }

    // one thing painted on a canvas, at its place on it. 'sourced' is the entry the layer took itself
    public record Layer(String id,
                        String name,
                        int x,
                        int y,
                        int width,
                        int height,
                        @Nullable Icon icon,
                        @Nullable String glyph,
                        List<String> text,
                        DialogConfig.Align align,
                        @Nullable Key font,
                        List<String> tooltip,
                        List<String> actions,
                        double cooldown,
                        @Nullable String cooldownMessage,
                        Map<String, String> vars,
                        @Nullable Sourced sourced,
                        @Nullable Sourced about
    ) implements Click {
        public Layer {
            text = List.copyOf(text);
            tooltip = List.copyOf(tooltip);
            actions = List.copyOf(actions);
            vars = frozen(vars);
        }

        // whether the layer's box answers the mouse
        public boolean interactive() {
            return width > 0 && height > 0
                    && (!actions.isEmpty() || !tooltip.isEmpty() || sourced != null || described());
        }

        // whether hovering shows the layer's item. One that is only a model has nothing to say
        boolean hoversItem() {
            return icon != null && (icon.look().is(LayerFields.SOURCE_ITEM)
                    || icon.look().get(ItemFields.MATERIAL) != null || described());
        }

        // whether the item has a name or lore of its own. A plain icon leaves the mouse to what is under it
        private boolean described() {
            return icon != null && LayerFields.describesItem(icon.look());
        }

        public boolean overlaps(Layer other) {
            return x < other.x + other.width && other.x < x + width
                    && y < other.y + other.height && other.y < y + height;
        }
    }

    // Inputs

    public sealed interface Input {

        String key();

        String label();

        // The value this input holds in the client's answer, or null when the answer is one it could never have sent
        @Nullable String answer(DialogResponseView response);

        record Text(String key,
                    String label,
                    boolean labelVisible,
                    int width,
                    String value,
                    int maxLength,
                    boolean multiline,
                    @Nullable Integer maxLines,
                    @Nullable Integer height,
                    @Nullable Validation validation
        ) implements Input {

            @Override
            public @Nullable String answer(DialogResponseView response) {
                String raw = response.getText(key());

                return raw != null ? accept(raw) : null;
            }

            // The typed text, trimmed, with control characters removed (and line breaks, unless 'multiline'), cut
            // to the limits
            public String accept(String raw) {
                return clean(raw, multiline, maxLines, maxLength);
            }

            public static String clean(String raw,
                                       boolean multiline,
                                       @Nullable Integer maxLines,
                                       int maxLength) {
                StringBuilder text = new StringBuilder(raw.length());

                for (int i = 0; i < raw.length(); i++) {
                    char c = raw.charAt(i);

                    if (c == '\n' ? multiline : !Character.isISOControl(c)) {
                        text.append(c);
                    }
                }

                String cleaned = text.toString().trim();

                if (multiline && maxLines != null) {
                    String[] lines = cleaned.split("\n", -1);

                    if (lines.length > maxLines) {
                        cleaned = String.join("\n", Arrays.copyOf(lines, maxLines));
                    }
                }

                if (cleaned.length() > maxLength) {
                    int end = maxLength;

                    if (end > 0 && Character.isHighSurrogate(cleaned.charAt(end - 1))) {
                        end--;
                    }

                    cleaned = cleaned.substring(0, end);
                }

                return cleaned;
            }
        }

        record Bool(String key,
                    String label,
                    boolean checked,
                    String onTrue,
                    String onFalse
        ) implements Input {

            @Override
            public @Nullable String answer(DialogResponseView response) {
                Boolean ticked = response.getBoolean(key());

                return ticked != null ? accept(ticked) : null;
            }

            public String accept(boolean checked) {
                return checked ? onTrue : onFalse;
            }
        }

        record Select(String key,
                      String label,
                      boolean labelVisible,
                      int width,
                      Map<String, String> options,
                      String selected
        ) implements Input {

            public Select {
                options = Collections.unmodifiableMap(new LinkedHashMap<>(options));
            }

            @Override
            public @Nullable String answer(DialogResponseView response) {
                String option = response.getText(key());

                return option != null ? accept(option) : null;
            }

            // The key itself, or null when the dialog has no such option
            public @Nullable String accept(String option) {
                return options.containsKey(option) ? option : null;
            }
        }

        // 'step' is the grid the allowed values sit on, from 'min'. 'decimals' is how many places a value keeps.
        record Slider(String key,
                      String label,
                      int width,
                      @Nullable String labelFormat,
                      double min,
                      double max,
                      @Nullable Double step,
                      int decimals,
                      double initial
        ) implements Input {

            private static final double EPSILON = 1e-9;

            @Override
            public @Nullable String answer(DialogResponseView response) {
                Float number = response.getFloat(key());

                return number != null ? accept(number) : null;
            }

            // The value as text, clamped and snapped to the grid, or null for something that isn't a number
            public @Nullable String accept(double raw) {
                return Double.isFinite(raw)
                        ? format(snap(raw, min, max, step, decimals), decimals)
                        : null;
            }

            public static double snap(double raw,
                                      double min,
                                      double max,
                                      @Nullable Double step,
                                      int decimals) {
                double value = Math.clamp(raw, min, max);

                if (step != null) {
                    long last = (long) Math.floor((max - min) / step + EPSILON);
                    long taken = Math.min(Math.round((value - min) / step), last);

                    value = min + taken * step;
                }

                return BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP).doubleValue();
            }

            // Whole values have no decimal point
            public static String format(double value,
                                        int decimals) {
                return BigDecimal.valueOf(value)
                        .setScale(decimals, RoundingMode.HALF_UP)
                        .stripTrailingZeros()
                        .toPlainString();
            }
        }

        record Validation(boolean required,
                          @Nullable Pattern pattern,
                          boolean patternBroken,
                          @Nullable DialogConfig.NumberKind number,
                          @Nullable Double min,
                          @Nullable Double max,
                          String error
        ) {
            private static final Pattern INTEGER = Pattern.compile("-?\\d+");
            private static final Pattern DECIMAL = Pattern.compile("-?\\d+(?:\\.\\d+)?");

            // The checks in the order a player hears about them: required, number, bounds, pattern. An empty value
            // that isn't required passes without the rest
            public boolean accepts(String value) {
                if (value.isEmpty()) {
                    return !required;
                }

                if (number != null) {
                    Pattern format = number == DialogConfig.NumberKind.INTEGER ? INTEGER : DECIMAL;

                    if (!format.matcher(value).matches()) {
                        return false;
                    }

                    BigDecimal parsed = new BigDecimal(value);

                    if (min != null && parsed.compareTo(BigDecimal.valueOf(min)) < 0) {
                        return false;
                    }

                    if (max != null && parsed.compareTo(BigDecimal.valueOf(max)) > 0) {
                        return false;
                    }
                }

                if (patternBroken) {
                    return false;
                }

                return pattern == null || pattern.matcher(value).matches();
            }

            // The error line for input 'key'. %value% becomes that input's own placeholder, so typed text reaches
            // the screen the way all typed text does: escaped, and never read as a placeholder itself
            public String message(String key) {
                return error
                        .replace("%value%", "%" + INPUT_PREFIX + key + "%")
                        .replace("%min%", plain(min))
                        .replace("%max%", plain(max));
            }

            private static String plain(@Nullable Double bound) {
                return bound == null ? "" : BigDecimal.valueOf(bound).stripTrailingZeros().toPlainString();
            }
        }
    }

    // Buttons

    public record Button(String id,
                         String name,
                         String label,
                         List<String> tooltip,
                         int width,
                         List<String> actions,
                         boolean readsInputs,
                         @Nullable String url,
                         @Nullable String copy,
                         @Nullable String suggest,
                         boolean validate,
                         double cooldown,
                         @Nullable String cooldownMessage,
                         Map<String, String> vars,
                         @Nullable Sourced about
    ) implements Click {
        public static final String EXIT = "exit";

        public Button {
            tooltip = List.copyOf(tooltip);
            actions = List.copyOf(actions);
            vars = frozen(vars);
        }

        // 'url', 'copy' and 'suggest' are carried out by the client
        public boolean clientSide() {
            return url != null || copy != null || suggest != null;
        }

        // whether a click has to reach the server. A button with nothing to run, check or time just leaves it to
        // 'after-action'. 'exit' always reports, because the dialog closes once its actions are done
        public boolean reported() {
            return !clientSide() && (id.equals(EXIT) || !actions.isEmpty() || validate || cooldown > 0);
        }
    }
}