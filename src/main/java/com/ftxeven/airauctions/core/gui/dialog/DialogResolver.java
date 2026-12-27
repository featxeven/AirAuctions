package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.condition.ConditionEvaluator;
import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Grid;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.config.Tiered;
import com.ftxeven.airauctions.core.gui.dialog.DialogPass.Copy;
import com.ftxeven.airauctions.core.gui.dialog.DialogPass.Spot;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.message.Lines;
import com.ftxeven.airauctions.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.ftxeven.airauctions.core.gui.config.DialogMetrics.SLOT;
import static com.ftxeven.airauctions.core.gui.config.Schemas.*;
import static com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog.INPUT_PREFIX;

// the counterpart of Items#resolve: settles a dialog against the placeholders and the values its inputs hold
public final class DialogResolver {

    private static final int TEXT_WIDTH = 200;
    private static final int BUTTON_WIDTH = 150;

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
                        config.body().values().stream()
                                .flatMap(DialogConfig.Body::walk)
                                .map(DialogConfig.LayerConfig::tiered),
                        config.buttons().values().stream())
                .flatMap(Function.identity())
                .map(Tiered::base)
                .filter(props -> list.equals(props.get(SOURCE)))
                .mapToInt(props -> Grid.copies(props.get(REPEAT)))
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

        DialogScope base = new DialogScope(viewer, source.guiId(), source.placeholders(), conditions, warn);
        InputResolver.Inputs inputs = InputResolver.resolve(config, base, carried);
        DialogPass pass = new DialogPass(source, base.withInputs(inputs.values()), items);

        return new ResolvedDialog(
                source.guiId(),
                config.type(),
                config.columns(),
                settings.title(),
                settings.canClose(),
                settings.afterAction(),
                settings.trimLore(),
                source.openTick(),
                body(config, errors, pass),
                inputs.drawn(),
                buttons(config, pass),
                exit(config, pass),
                inputs.values(),
                pass.scope().placeholders(),
                display(source.placeholders(), config, inputs.values()),
                source.flagResolver()
        );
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

    // Body

    private static List<ResolvedDialog.Body> body(DialogConfig config,
                                                  Map<String, String> errors,
                                                  DialogPass pass) {
        List<ResolvedDialog.Body> out = new ArrayList<>();
        int position = 0;

        for (Map.Entry<String, DialogConfig.Body> entry : config.body().entrySet()) {
            DialogConfig.Body body = entry.getValue();

            for (Copy copy : pass.copies(body.tiered(), Spot.root("canvas." + position++, entry.getKey()))) {
                ResolvedDialog.Body resolved = switch (body.type()) {
                    case TEXT -> textBody(copy, pass);
                    case ITEM -> itemBody(copy, pass);
                    case CANVAS -> CanvasResolver.resolve(body, copy, pass);
                };

                if (resolved != null) {
                    out.add(resolved);
                }
            }
        }

        config.inputs().keySet().forEach(key -> {
            String error = errors.get(key);

            if (error != null) {
                out.add(new ResolvedDialog.Body.Text("error-" + key, List.of(error), TEXT_WIDTH, Map.of()));
            }
        });

        return out;
    }

    private static ResolvedDialog.Body textBody(Copy copy,
                                                DialogPass pass) {
        return new ResolvedDialog.Body.Text(
                copy.spot().name(),
                Lines.gate(copy.props().get(TEXT, List.of()), copy.flags(pass.source().flagResolver())),
                copy.props().get(WIDTH, TEXT_WIDTH),
                copy.spot().vars());
    }

    private static ResolvedDialog.Body itemBody(Copy copy,
                                                DialogPass pass) {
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
                props.get(BodyFields.ITEM_WIDTH, SLOT),
                props.get(BodyFields.HEIGHT, SLOT),
                copy.spot().vars(),
                copy.sourced());
    }

    // Buttons

    private static List<ResolvedDialog.Button> buttons(DialogConfig config,
                                                       DialogPass pass) {
        List<ResolvedDialog.Button> buttons = new ArrayList<>();
        int index = 0;

        for (Map.Entry<String, Tiered> entry : config.buttons().entrySet()) {
            for (Copy copy : pass.copies(entry.getValue(), Spot.root("button." + index++, entry.getKey()))) {
                buttons.add(button(copy, pass));
            }
        }

        return buttons;
    }

    private static ResolvedDialog.@Nullable Button exit(DialogConfig config,
                                                        DialogPass pass) {
        if (config.exit() == null) {
            return null;
        }

        return pass.copies(config.exit(), Spot.root(ResolvedDialog.Button.EXIT, "exit")).stream()
                .findFirst()
                .map(copy -> button(copy, pass))
                .orElse(null);
    }

    // one with a 'source' takes what it doesn't write itself from the entry
    private static ResolvedDialog.Button button(Copy copy,
                                                DialogPass pass) {
        Props props = copy.props();
        Spot spot = copy.spot();
        DialogScope scope = copy.scope();
        Items.Resolved drawn = copy.drawn();
        Props item = drawn != null ? drawn.props() : Props.EMPTY;
        List<String> written = props.get(ACTIONS);

        return new ResolvedDialog.Button(
                spot.id(),
                spot.name(),
                props.get(LABEL, item.get(ItemFields.DISPLAY_NAME, "")),
                Lines.gate(props.get(TOOLTIP, item.get(ItemFields.LORE, List.of())),
                        copy.flags(pass.source().flagResolver())),
                props.get(WIDTH, BUTTON_WIDTH),
                written != null ? written : copy.leftClick(),
                written != null,
                scope.applyNullable(props.get(ButtonFields.URL)),
                scope.applyNullable(props.get(ButtonFields.COPY)),
                scope.applyNullable(props.get(ButtonFields.SUGGEST)),
                props.is(ButtonFields.VALIDATE),
                copy.cooldown(),
                copy.cooldownMessage(),
                spot.vars(),
                spot.about()
        );
    }
}