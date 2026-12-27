package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.condition.ExprEvaluator;
import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Grid;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.ItemConfig.ClickType;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.config.Schemas.*;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.message.Lines;
import com.ftxeven.airauctions.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;

import static com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog.INPUT_PREFIX;

// the counterpart of Items#resolve: settles every 'repeat', 'source', 'priority' and 'hidden' against the
// placeholders and the values the inputs hold, and works out what each input is and holds
public final class DialogResolver {

    private static final int TEXT_WIDTH = 200;
    private static final int ITEM_SIZE = 16;
    private static final int BUTTON_WIDTH = 150;
    private static final int INPUT_WIDTH = 200;
    private static final int DEFAULT_MAX_LENGTH = 32;
    private static final int SLIDER_DECIMALS = 2;
    private static final int MAX_CANVAS_WIDTH = 1006;

    private final ConditionEvaluator conditions;
    private final Items items;
    private final Consumer<String> warn;

    public DialogResolver(ConditionEvaluator conditions,
                          Items items,
                          Consumer<String> warn) {
        this.conditions = conditions;
        this.items = items;
        this.warn = warn;
    }

    // how many entries of 'list' one page of the dialog holds: the most copies any element naming it has. Read off
    // the configuration alone, as a screen asks before it has loaded anything
    public static int places(DialogConfig config,
                             String list) {
        return Stream.of(
                        config.body().values().stream().map(DialogConfig.Body::tiered),
                        config.body().values().stream().flatMap(DialogConfig.Body::walk).map(DialogConfig.Layer::tiered),
                        config.buttons().values().stream())
                .flatMap(Function.identity())
                .map(Tiered::base)
                .filter(props -> list.equals(props.get(BodyFields.SOURCE)))
                .mapToInt(props -> DialogConfig.copies(props.get(BodyFields.REPEAT)))
                .max()
                .orElse(0);
    }

    // 'carried' holds the value each input had when the dialog was last shown or answered, by key: empty the first
    // time. 'errors' is a message per input that failed validation, shown at the end of the body
    public ResolvedDialog resolve(Player viewer,
                                  DialogSource source,
                                  Map<String, String> carried,
                                  Map<String, String> errors) {
        DialogConfig config = source.config();
        GuiSettings.Dialog settings = source.settings();
        Scope base = new Scope(viewer, source.guiId(), source.placeholders());
        Scope tiers = tierScope(base, config, carried);

        Map<String, String> values = new LinkedHashMap<>();
        List<ResolvedDialog.Input> inputs = new ArrayList<>();

        config.inputs().forEach((key, input) -> {
            Outcome outcome = readInput(key, input.type(), tiers.resolve(input.tiered()), base, carried, true);

            values.put(key, outcome.value());

            if (outcome.input() != null) {
                inputs.add(outcome.input());
            }
        });

        Pass pass = new Pass(source, base.with(values), new HashMap<>());
        List<ResolvedDialog.Body> body = new ArrayList<>();
        int position = 0;

        for (Map.Entry<String, DialogConfig.Body> entry : config.body().entrySet()) {
            readBody(entry.getValue(), Spot.root("canvas." + position++, entry.getKey()), pass, body);
        }

        config.inputs().keySet().forEach(key -> {
            String error = errors.get(key);

            if (error != null) {
                body.add(new ResolvedDialog.Body.Text("error-" + key, List.of(error), TEXT_WIDTH, Map.of()));
            }
        });

        List<ResolvedDialog.Button> buttons = new ArrayList<>();
        int index = 0;

        for (Map.Entry<String, Tiered> entry : config.buttons().entrySet()) {
            for (Copy copy : copies(entry.getValue(), Spot.root("button." + index++, entry.getKey()), pass)) {
                buttons.add(button(copy, pass));
            }
        }

        ResolvedDialog.Button exit = config.exit() == null
                ? null
                : copies(config.exit(), Spot.root(ResolvedDialog.Button.EXIT, "exit"), pass).stream()
                  .findFirst()
                  .map(copy -> button(copy, pass))
                  .orElse(null);

        return new ResolvedDialog(
                source.guiId(),
                config.type(),
                config.columns(),
                settings.title(),
                settings.canClose(),
                settings.afterAction(),
                settings.trimLore(),
                source.openTick(),
                body,
                inputs,
                buttons,
                exit,
                values,
                pass.scope().placeholders,
                display(source.placeholders(), config, values),
                source.flagResolver()
        );
    }

    // what an input's own conditions see
    private Scope tierScope(Scope base,
                            DialogConfig config,
                            Map<String, String> carried) {
        if (config.inputs().values().stream().noneMatch(input -> input.tiered().hasTiers())) {
            return base;
        }

        Map<String, String> seeds = new LinkedHashMap<>();

        config.inputs().forEach((key, input) ->
                seeds.put(key, readInput(key, input.type(), input.tiered().base(), base, carried, false).value()));

        return base.with(seeds);
    }

    private static Map<String, String> display(Map<String, String> sourcePlaceholders,
                                               DialogConfig config,
                                               Map<String, String> values) {
        Map<String, String> display = new LinkedHashMap<>(sourcePlaceholders);

        values.forEach((key, value) -> display.put(
                INPUT_PREFIX + key,
                config.inputs().get(key).type() == DialogConfig.ControlType.TEXT ? Placeholders.typed(value) : value
        ));

        return display;
    }

    // Copies

    // every copy of an element that is shown. One with a 'source' takes the entry of its own number, and is left out
    // when the list has nothing there
    private List<Copy> copies(Tiered element,
                              Spot parent,
                              Pass pass) {
        Scope outer = pass.scope().and(parent.vars());
        Grid grid = Grid.of(outer.numbers(outer.resolve(element).get(BodyFields.REPEAT)));
        int total = grid != null ? grid.size() : 1;
        List<Copy> copies = new ArrayList<>(total);

        for (int i = 0; i < total; i++) {
            Map<String, String> vars = new HashMap<>(parent.vars());
            String id = parent.id();
            String name = parent.name();
            int column = 0;
            int row = 0;

            if (grid != null) {
                column = i % grid.columns();
                row = i / grid.columns();
                id += "_" + i;
                grid.count(vars, i);
            }

            Scope scope = pass.scope().and(vars);
            Props props = scope.resolve(element);
            ResolvedDialog.Sourced sourced = null;
            String list = props.get(BodyFields.SOURCE);

            if (list != null) {
                sourced = take(list, i, scope.viewer, pass);

                if (sourced == null) {
                    continue;
                }

                name += "#" + (i + 1);
                vars.putAll(sourced.entry().placeholders());
                vars.put("entry_kind", Objects.requireNonNullElse(sourced.entry().kind(), ""));
                scope = pass.scope().and(vars);
                props = scope.resolve(element); // its tiers now see the entry
            }

            // 'hidden' is the same key on every element
            if (!props.is(BodyFields.HIDDEN)) {
                ResolvedDialog.Sourced about = sourced != null ? sourced : parent.about();
                Spot spot = new Spot(id, name, parent.x(), parent.y(), vars, about);

                copies.add(new Copy(spot, i, column, row, scope, props, sourced));
            }
        }

        return copies;
    }

    // the entry at 'index' of the screen's list, as it would draw it. Null when there is none
    private ResolvedDialog.@Nullable Sourced take(String list,
                                                  int index,
                                                  Player viewer,
                                                  Pass pass) {
        List<RenderEntry> entries = pass.entries(list);

        if (index >= entries.size()) {
            return null;
        }

        RenderEntry entry = entries.get(index);
        Items.Resolved resolved = items.resolve(entry.template(), viewer, entry.placeholders(), entry.flags(),
                pass.source().openTick(), entry.baseItem());

        return resolved != null ? new ResolvedDialog.Sourced(entry, resolved) : null;
    }

    // Body

    private void readBody(DialogConfig.Body body,
                          Spot spot,
                          Pass pass,
                          List<ResolvedDialog.Body> out) {
        for (Copy copy : copies(body.tiered(), spot, pass)) {
            ResolvedDialog.Body resolved = switch (body.type()) {
                case TEXT -> textBody(copy, pass);
                case ITEM -> itemBody(copy, pass);
                case CANVAS -> canvasBody(body, copy, pass);
            };

            if (resolved != null) {
                out.add(resolved);
            }
        }
    }

    private ResolvedDialog.Body textBody(Copy copy,
                                         Pass pass) {
        return new ResolvedDialog.Body.Text(
                copy.spot().name(),
                Lines.gate(copy.props().get(BodyFields.TEXT, List.of()), copy.flags(pass.source().flagResolver())),
                copy.props().get(BodyFields.WIDTH, TEXT_WIDTH),
                copy.spot().vars());
    }

    private ResolvedDialog.Body itemBody(Copy copy,
                                         Pass pass) {
        Props props = copy.props();
        DialogConfig.Description description = props.get(BodyFields.DESCRIPTION);

        ResolvedDialog.Body.Description text = description != null && description.text() != null
                ? new ResolvedDialog.Body.Description(
                Lines.gate(description.text(), copy.flags(pass.source().flagResolver())),
                description.width() != null ? description.width() : TEXT_WIDTH)
                : null;

        return new ResolvedDialog.Body.Item(
                copy.spot().name(),
                props,
                text,
                !Boolean.FALSE.equals(props.get(BodyFields.SHOW_DECORATIONS)),
                !props.is(ItemFields.HIDE_TOOLTIP),
                props.get(BodyFields.ITEM_WIDTH, ITEM_SIZE),
                props.get(BodyFields.HEIGHT, ITEM_SIZE),
                copy.spot().vars(),
                copy.sourced());
    }

    // Canvas

    private ResolvedDialog.@Nullable Body canvasBody(DialogConfig.Body body,
                                                     Copy copy,
                                                     Pass pass) {
        String name = copy.spot().name();
        List<Integer> size = copy.scope().numbers(copy.props().get(BodyFields.SIZE));

        if (size.size() != 2 || size.get(0) < 1 || size.get(0) > MAX_CANVAS_WIDTH || size.get(1) < 1) {
            warn.accept("Canvas '" + name + "' in GUI '" + pass.source().guiId() + "' needs 'size: [width, height]', "
                    + "the width up to " + MAX_CANVAS_WIDTH);
            return null;
        }

        List<ResolvedDialog.Layer> painted = new ArrayList<>();
        paint(body.layers(), copy.spot(), 0, pass, painted);

        return new ResolvedDialog.Body.Canvas(
                name, size.get(0), size.get(1), copy.props().get(BodyFields.FONT, PackFonts.DEFAULT), painted);
    }

    // adds every copy of the layers to the canvas, each before what is inside it. 'body' is the body under the canvas
    // that the first real item among them takes, whether it shows or not
    private void paint(Map<String, DialogConfig.Layer> layers,
                       Spot parent,
                       int body,
                       Pass pass,
                       List<ResolvedDialog.Layer> painted) {
        int number = 0;

        for (Map.Entry<String, DialogConfig.Layer> entry : layers.entrySet()) {
            DialogConfig.Layer layer = entry.getValue();
            int each = layer.itemsPerCopy();

            for (Copy copy : copies(layer.tiered(), parent.child(number++, entry.getKey()), pass)) {
                if (painted.size() >= DialogConfig.MAX_COPIES) {
                    warn.accept("'" + copy.spot().name() + "' in GUI '" + pass.source().guiId()
                            + "' takes its canvas past " + DialogConfig.MAX_COPIES + " layers, the rest aren't drawn");
                    return;
                }

                paintCopy(layer, copy, body + copy.index() * each, pass, painted);
            }

            body += layer.copies() * each;
        }
    }

    private void paintCopy(DialogConfig.Layer layer,
                           Copy copy,
                           int body,
                           Pass pass,
                           List<ResolvedDialog.Layer> painted) {
        Props props = copy.props();
        Spot spot = copy.spot();
        Cell cell = Cell.of(props, copy.scope()::numbers);

        int x = spot.x() + cell.left(copy.column());
        int y = spot.y() + cell.top(copy.row());

        Function<String, String> flags = copy.flags(pass.source().flagResolver());
        Items.Resolved drawn = copy.sourced() != null ? copy.sourced().resolved() : null;

        painted.add(new ResolvedDialog.Layer(
                spot.id(),
                spot.name(),
                x,
                y,
                cell.width(),
                cell.height(),
                LayerFields.drawsItem(props) ? new ResolvedDialog.Icon(props, body) : null,
                props.get(LayerFields.GLYPH),
                Lines.gate(props.get(BodyFields.TEXT, List.of()), flags),
                props.get(LayerFields.ALIGN, DialogConfig.Align.LEFT),
                props.get(BodyFields.FONT),
                Lines.gate(props.get(ButtonFields.TOOLTIP, List.of()), flags),
                props.get(ButtonFields.ACTIONS, leftClick(drawn)),
                props.get(ButtonFields.COOLDOWN, drawn != null ? drawn.cooldown() : 0.0),
                props.get(ButtonFields.COOLDOWN_MESSAGE, drawn != null ? drawn.cooldownMessage() : null),
                spot.vars(),
                copy.sourced(),
                spot.about()
        ));

        paint(layer.layers(), spot.at(x, y), body + (layer.drawsItem() ? 1 : 0), pass, painted);
    }

    // Buttons

    // one with a 'source' takes what it doesn't write itself from the entry
    private ResolvedDialog.Button button(Copy copy,
                                         Pass pass) {
        Props props = copy.props();
        Spot spot = copy.spot();
        Items.Resolved drawn = copy.sourced() != null ? copy.sourced().resolved() : null;
        Props item = drawn != null ? drawn.props() : Props.EMPTY;
        List<String> written = props.get(ButtonFields.ACTIONS);

        return new ResolvedDialog.Button(
                spot.id(),
                spot.name(),
                props.get(ButtonFields.LABEL, item.get(ItemFields.DISPLAY_NAME, "")),
                Lines.gate(props.get(ButtonFields.TOOLTIP, item.get(ItemFields.LORE, List.of())),
                        copy.flags(pass.source().flagResolver())),
                props.get(ButtonFields.WIDTH, BUTTON_WIDTH),
                written != null ? written : leftClick(drawn),
                written != null,
                copy.scope().applyNullable(props.get(ButtonFields.URL)),
                copy.scope().applyNullable(props.get(ButtonFields.COPY)),
                copy.scope().applyNullable(props.get(ButtonFields.SUGGEST)),
                props.is(ButtonFields.VALIDATE),
                props.get(ButtonFields.COOLDOWN, drawn != null ? drawn.cooldown() : 0.0),
                props.get(ButtonFields.COOLDOWN_MESSAGE, drawn != null ? drawn.cooldownMessage() : null),
                spot.vars(),
                spot.about()
        );
    }

    // what a left click on the entry runs in an inventory
    private static List<String> leftClick(Items.@Nullable Resolved drawn) {
        return drawn != null ? drawn.actions().getOrDefault(ClickType.LEFT, List.of()) : List.of();
    }

    // Inputs

    private Outcome readInput(String key,
                              DialogConfig.ControlType type,
                              Props props,
                              Scope scope,
                              Map<String, String> carried,
                              boolean report) {
        boolean hidden = props.is(InputFields.HIDDEN);

        String previous = hidden ? null : carried.get(key);

        return switch (type) {
            case TEXT -> readText(key, props, hidden, scope, previous);
            case BOOLEAN -> readBoolean(key, props, hidden, scope, previous);
            case SELECT -> readSelect(key, props, hidden, scope, previous);
            case SLIDER -> readSlider(key, props, hidden, scope, previous, report);
        };
    }

    private Outcome readText(String key,
                             Props props,
                             boolean hidden,
                             Scope scope,
                             @Nullable String previous) {
        DialogConfig.Multiline multiline = props.get(InputFields.MULTILINE);
        boolean multi = multiline != null;
        Integer maxLines = multi ? multiline.maxLines() : null;
        Integer height = multi ? multiline.height() : null;
        int maxLength = props.get(InputFields.MAX_LENGTH, DEFAULT_MAX_LENGTH);
        String initial = props.get(InputFields.INITIAL);

        String source = previous != null ? previous : initial != null ? scope.apply(initial) : "";
        String value = ResolvedDialog.Input.Text.clean(source, multi, maxLines, maxLength);

        if (hidden) {
            return new Outcome(null, value);
        }

        return new Outcome(
                new ResolvedDialog.Input.Text(
                        key,
                        label(props),
                        !Boolean.FALSE.equals(props.get(InputFields.LABEL_VISIBLE)),
                        props.get(InputFields.WIDTH, INPUT_WIDTH),
                        value,
                        maxLength,
                        multi,
                        maxLines,
                        height,
                        readValidation(props.get(InputFields.VALIDATE), scope)
                ),
                value
        );
    }

    private Outcome readBoolean(String key,
                                Props props,
                                boolean hidden,
                                Scope scope,
                                @Nullable String previous) {
        String onTrue = props.get(InputFields.ON_TRUE, "true");
        String onFalse = props.get(InputFields.ON_FALSE, "false");
        String initial = props.get(InputFields.INITIAL);

        // Anything but 'true' from a placeholder counts as unchecked
        boolean checked = previous != null
                ? previous.equals(onTrue)
                : initial != null && "true".equalsIgnoreCase(scope.apply(initial).trim());

        String value = checked ? onTrue : onFalse;

        if (hidden) {
            return new Outcome(null, value);
        }

        return new Outcome(new ResolvedDialog.Input.Bool(key, label(props), checked, onTrue, onFalse), value);
    }

    private Outcome readSelect(String key,
                               Props props,
                               boolean hidden,
                               Scope scope,
                               @Nullable String previous) {
        Map<String, String> options = props.get(InputFields.OPTIONS, Map.of());
        String first = options.keySet().iterator().next();
        String initialText = props.get(InputFields.INITIAL);
        String initial = initialText != null ? scope.apply(initialText).trim() : first;

        if (!options.containsKey(initial)) {
            initial = first;
        }

        String selected = previous != null && options.containsKey(previous) ? previous : initial;

        if (hidden) {
            return new Outcome(null, selected);
        }

        return new Outcome(
                new ResolvedDialog.Input.Select(
                        key,
                        label(props),
                        !Boolean.FALSE.equals(props.get(InputFields.LABEL_VISIBLE)),
                        props.get(InputFields.WIDTH, INPUT_WIDTH),
                        options,
                        selected
                ),
                selected
        );
    }

    private Outcome readSlider(String key,
                               Props props,
                               boolean hidden,
                               Scope scope,
                               @Nullable String previous,
                               boolean report) {
        Double min = scope.number(props.get(InputFields.MIN));
        Double max = scope.number(props.get(InputFields.MAX));
        Double step = readStep(key, props.get(InputFields.STEP), scope, report && !hidden);
        Double initial = scope.number(props.get(InputFields.INITIAL));
        int decimals = step != null ? decimalsOf(step) : SLIDER_DECIMALS;

        if (hidden) {
            Double value = initial != null ? initial : min;
            return new Outcome(null, value != null ? ResolvedDialog.Input.Slider.format(value, decimals) : "");
        }

        if (min == null || max == null) {
            if (report) {
                warn.accept("The 'min' or 'max' of slider '" + key + "' in GUI '" + scope.guiId
                        + "' isn't a number, it won't be shown");
            }

            return new Outcome(null, "");
        }

        if (max < min) {
            return new Outcome(null, "");
        }

        if (max.doubleValue() == min.doubleValue()) {
            return new Outcome(null, ResolvedDialog.Input.Slider.format(min, decimals));
        }

        Double carried = DialogConfig.number(previous);
        Double source = carried != null ? carried : initial;

        double start = source != null
                ? ResolvedDialog.Input.Slider.snap(source, min, max, step, decimals)
                : step != null
                  ? min
                  : ResolvedDialog.Input.Slider.snap((min + max) / 2, min, max, null, decimals);

        return new Outcome(
                new ResolvedDialog.Input.Slider(
                        key,
                        label(props),
                        props.get(InputFields.WIDTH, INPUT_WIDTH),
                        props.get(InputFields.LABEL_FORMAT),
                        min,
                        max,
                        step,
                        decimals,
                        start
                ),
                ResolvedDialog.Input.Slider.format(start, decimals)
        );
    }

    private @Nullable Double readStep(String key,
                                      @Nullable String raw,
                                      Scope scope,
                                      boolean report) {
        if (raw == null) {
            return null;
        }

        Double step = scope.number(raw);

        if (step == null || step <= 0) {
            if (report) {
                warn.accept("The 'step' of slider '" + key + "' in GUI '" + scope.guiId
                        + "' isn't a positive number, ignoring it");
            }

            return null;
        }

        return step;
    }

    private static int decimalsOf(double step) {
        return Math.clamp(BigDecimal.valueOf(step).stripTrailingZeros().scale(), 0, 6);
    }

    private ResolvedDialog.Input.@Nullable Validation readValidation(DialogConfig.@Nullable Validate validate,
                                                                     Scope scope) {
        if (validate == null) {
            return null;
        }

        Pattern pattern = null;
        boolean broken = false;

        if (validate.pattern() != null) {
            try {
                pattern = Pattern.compile(scope.apply(validate.pattern()));
            } catch (PatternSyntaxException e) {
                broken = true;
            }
        }

        return new ResolvedDialog.Input.Validation(
                validate.required(),
                pattern,
                broken,
                validate.number(),
                bound(validate.min(), "min", scope),
                bound(validate.max(), "max", scope),
                validate.error() // filled when it is shown, once
        );
    }

    private @Nullable Double bound(@Nullable String raw, String name, Scope scope) {
        if (raw == null) {
            return null;
        }

        Double bound = scope.number(raw);

        if (bound == null) {
            warn.accept("The '" + name + "' of a validation in GUI '" + scope.guiId + "' isn't a number, ignoring it");
        }

        return bound;
    }

    // Helpers

    private static String label(Props props) {
        return props.get(InputFields.LABEL, "");
    }

    private record Outcome(ResolvedDialog.@Nullable Input input,
                           String value
    ) {
    }

    // a layer's box as written, and where the copies of its 'repeat' put it
    record Cell(int x,
                int y,
                int width,
                int height,
                int gapX,
                int gapY) {

        // 'numbers' reads the fields of 'shape'
        static Cell of(Props shape,
                       Function<List<String>, List<Integer>> numbers) {
            List<Integer> at = numbers.apply(shape.get(LayerFields.AT));
            List<Integer> size = numbers.apply(shape.get(BodyFields.SIZE));
            List<Integer> gap = numbers.apply(shape.get(LayerFields.GAP));
            int gapX = gap.isEmpty() ? 0 : gap.getFirst();

            return new Cell(
                    at.size() == 2 ? at.get(0) : 0,
                    at.size() == 2 ? at.get(1) : 0,
                    size.size() == 2 ? size.get(0) : 0,
                    size.size() == 2 ? size.get(1) : 0,
                    gapX,
                    gap.size() < 2 ? gapX : gap.get(1));
        }

        int left(int column) {
            return x + column * (width + gapX);
        }

        int top(int row) {
            return y + row * (height + gapY);
        }
    }

    // what every element of one showing shares. Each list is asked for once
    private record Pass(DialogSource source,
                        Scope scope,
                        Map<String, List<RenderEntry>> lists) {

        private List<RenderEntry> entries(String list) {
            return lists.computeIfAbsent(list,
                    name -> Objects.requireNonNullElse(source.entries().apply(name), List.of()));
        }
    }

    // where an element sits: what it is called, the corner it is placed from, the placeholders of the copies around
    // it and the entry they are about
    private record Spot(String id,
                        String name,
                        int x,
                        int y,
                        Map<String, String> vars,
                        ResolvedDialog.@Nullable Sourced about) {

        private static Spot root(String id, String name) {
            return new Spot(id, name, 0, 0, Map.of(), null);
        }

        private Spot child(int number, String key) {
            return new Spot(id + "." + number, name + "." + key, x, y, vars, about);
        }

        private Spot at(int left, int top) {
            return new Spot(id, name, left, top, vars, about);
        }
    }

    // one copy of an element, settled. 'index' is its number among all copies, shown or not, and 'sourced' the entry
    // its own 'source' took
    private record Copy(Spot spot,
                        int index,
                        int column,
                        int row,
                        Scope scope,
                        Props props,
                        ResolvedDialog.@Nullable Sourced sourced) {

        // what answers the '=flag' prefixes of its lines
        private Function<String, String> flags(Function<String, String> dialog) {
            return spot.about() != null ? spot.about().entry().flags() : dialog;
        }
    }

    private final class Scope {

        private final Player viewer;
        private final String guiId;
        private final Map<String, String> placeholders;
        private final Function<String, String> resolver;

        private Scope(Player viewer,
                      String guiId,
                      Map<String, String> placeholders) {
            this.viewer = viewer;
            this.guiId = guiId;
            this.placeholders = placeholders;
            this.resolver = Placeholders.resolver(viewer, placeholders);
        }

        private Scope with(Map<String, String> values) {
            Map<String, String> merged = new HashMap<>(placeholders);

            values.forEach((key, value) -> merged.put(INPUT_PREFIX + key, value));

            return new Scope(viewer, guiId, merged);
        }

        private Scope and(Map<String, String> vars) {
            if (vars.isEmpty()) {
                return this;
            }

            Map<String, String> merged = new HashMap<>(placeholders);
            merged.putAll(vars);

            return new Scope(viewer, guiId, merged);
        }

        private String apply(String text) {
            return Placeholders.apply(viewer, text, placeholders);
        }

        private @Nullable String applyNullable(@Nullable String text) {
            return text != null ? apply(text) : null;
        }

        // a number or arithmetic, once its placeholders are filled. Null when it is neither
        private @Nullable Double number(@Nullable String raw) {
            if (raw == null) {
                return null;
            }

            // counters are filled the way the pack writer fills them, so both agree on where a copy is
            double value = ExprEvaluator.calculate(apply(DialogConfig.fill(raw, placeholders)));
            return Double.isFinite(value) ? value : null;
        }

        // the whole numbers of a '[x, y]' field. Empty when it isn't written or one of them isn't a number
        private List<Integer> numbers(@Nullable List<String> raw) {
            if (raw == null) {
                return List.of();
            }

            List<Integer> numbers = new ArrayList<>(raw.size());

            for (String value : raw) {
                Double number = number(value);

                if (number == null) {
                    warn.accept("'" + value + "' in GUI '" + guiId + "' isn't a number");
                    return List.of();
                }

                numbers.add((int) Math.round(number));
            }

            return numbers;
        }

        private Props resolve(Tiered tiered) {
            return tiered.resolve(required -> conditions.evaluate(required, resolver));
        }
    }
}