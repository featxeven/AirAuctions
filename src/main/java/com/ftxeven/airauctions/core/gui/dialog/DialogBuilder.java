package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.Fonts;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog.Body;
import com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog.Input;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.message.Lines;
import com.ftxeven.airauctions.core.message.Messenger;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

// the counterpart of Items#build: turns a ResolvedDialog into what the client is sent
public final class DialogBuilder {

    private static final int MAX_BODY_WIDTH = 1024;
    private static final int CANVAS_SLACK = 18; // keeps the client from wrapping a canvas line

    private final Messenger messenger;
    private final Items items;
    private final CanvasRenderer canvases;
    private final Consumer<String> warn;

    public DialogBuilder(Messenger messenger,
                         Items items,
                         Supplier<Fonts> fonts,
                         Consumer<String> warn) {
        this.messenger = messenger;
        this.items = items;
        this.canvases = new CanvasRenderer(messenger, items, fonts, warn);
        this.warn = warn;
    }

    @FunctionalInterface
    public interface ClickRoute {

        // the action of 'button' in 'dialog', or null when a click on it needn't reach the server
        @Nullable DialogAction route(ResolvedDialog dialog,
                                     ResolvedDialog.Button button);

        // 'drawn' with the click of a canvas layer on it. Left alone where canvases only show
        default Component clickable(Component drawn,
                                    ResolvedDialog.Layer layer) {
            return drawn;
        }
    }

    // Null when the dialog can't be shown as it is: what is left of its buttons doesn't fit its type
    public @Nullable Dialog build(Player viewer,
                                  ResolvedDialog resolved,
                                  ClickRoute route) {
        DialogType type = type(viewer, resolved, route);

        if (type == null) {
            return null;
        }

        DialogBase base = DialogBase.builder(line(viewer, resolved, resolved.title()))
                .canCloseWithEscape(resolved.canClose())
                .pause(false)
                .afterAction(afterAction(resolved.afterAction()))
                .body(body(viewer, resolved, route))
                .inputs(inputs(viewer, resolved))
                .build();

        return Dialog.create(factory -> factory.empty().base(base).type(type));
    }

    // a screen entry's item, as an inventory would draw it
    static ItemStack stack(Items items,
                           Player viewer,
                           ResolvedDialog dialog,
                           ResolvedDialog.Sourced sourced,
                           String context) {
        return items.build(
                sourced.resolved().props(),
                viewer,
                sourced.entry().placeholders(),
                sourced.resolved().flagResolver(),
                dialog.trimLore(),
                context,
                dialog.openTick(),
                sourced.entry().baseItem()
        );
    }

    // Type

    private @Nullable DialogType type(Player viewer,
                                      ResolvedDialog resolved,
                                      ClickRoute route) {
        List<ResolvedDialog.Button> shown = resolved.buttons();

        return switch (resolved.type()) {
            case NOTICE -> shown.size() == 1
                    ? DialogType.notice(button(viewer, resolved, shown.getFirst(), route))
                    : unavailable(resolved, "needs exactly one button", shown.size());
            case CONFIRMATION -> shown.size() == 2
                    ? DialogType.confirmation(
                    button(viewer, resolved, shown.get(0), route),
                    button(viewer, resolved, shown.get(1), route))
                    : unavailable(resolved, "needs exactly two buttons", shown.size());
            case MULTI_ACTION -> {
                ActionButton exit = resolved.exit() != null
                        ? button(viewer, resolved, resolved.exit(), route)
                        : null;

                if (!shown.isEmpty()) {
                    yield DialogType.multiAction(buttons(viewer, resolved, shown, route), exit, resolved.columns());
                }

                // empty lists can leave nothing but the way out
                yield exit != null
                        ? DialogType.notice(exit)
                        : unavailable(resolved, "needs at least one button", 0);
            }
        };
    }

    private @Nullable DialogType unavailable(ResolvedDialog resolved,
                                             String need,
                                             int shown) {
        warn.accept("GUI '" + resolved.guiId() + "' has a " + resolved.type() + " dialog that " + need
                + " but shows " + shown + " right now ('hidden' or 'repeat' changes the count), it can't be shown");
        return null;
    }

    private static DialogBase.DialogAfterAction afterAction(GuiSettings.Dialog.AfterAction action) {
        return switch (action) {
            case NONE -> DialogBase.DialogAfterAction.NONE;
            case CLOSE -> DialogBase.DialogAfterAction.CLOSE;
            case WAIT_FOR_RESPONSE -> DialogBase.DialogAfterAction.WAIT_FOR_RESPONSE;
        };
    }

    // Body

    private List<DialogBody> body(Player viewer,
                                  ResolvedDialog resolved,
                                  ClickRoute route) {
        List<DialogBody> body = new ArrayList<>(resolved.body().size());

        for (Body entry : resolved.body()) {
            switch (entry) {
                case Body.Text text -> {
                    Component message = lines(viewer, resolved, text.lines(), resolved.display(text.vars()), false);

                    if (message != null) {
                        body.add(DialogBody.plainMessage(message, text.width()));
                    }
                }
                case Body.Item item -> body.add(item(viewer, resolved, item));
                case Body.Canvas canvas -> body.add(DialogBody.plainMessage(
                        canvases.render(viewer, resolved, canvas, route),
                        Math.min(MAX_BODY_WIDTH, canvas.width() + CANVAS_SLACK)));
            }
        }

        return body;
    }

    private DialogBody item(Player viewer,
                            ResolvedDialog resolved,
                            Body.Item entry) {
        String context = "GUI '" + resolved.guiId() + "', body '" + entry.name() + "'";
        ResolvedDialog.Sourced sourced = entry.sourced();
        Map<String, String> display = resolved.display(entry.vars());

        // what the entry writes itself goes on top of what the screen drew
        ItemStack stack = items.build(
                entry.fields(),
                viewer,
                display,
                sourced != null ? sourced.entry().flags() : resolved.flagResolver(),
                resolved.trimLore(),
                context,
                resolved.openTick(),
                sourced != null ? stack(items, viewer, resolved, sourced, context) : null
        );

        var builder = DialogBody.item(stack)
                .showDecorations(entry.showDecorations())
                .showTooltip(entry.showTooltip())
                .width(entry.width())
                .height(entry.height());

        if (entry.description() != null) {
            Component description = lines(viewer, resolved, entry.description().lines(), display, false);

            if (description != null) {
                builder.description(DialogBody.plainMessage(description, entry.description().width()));
            }
        }

        return builder.build();
    }

    // Inputs

    private List<DialogInput> inputs(Player viewer,
                                     ResolvedDialog resolved) {
        List<DialogInput> inputs = new ArrayList<>(resolved.inputs().size());

        for (Input input : resolved.inputs()) {
            inputs.add(input(viewer, resolved, input));
        }

        return inputs;
    }

    private DialogInput input(Player viewer,
                              ResolvedDialog resolved,
                              Input input) {
        Component label = line(viewer, resolved, input.label());

        return switch (input) {
            case Input.Text text -> text(label, text);
            case Input.Bool bool -> DialogInput.bool(bool.key(), label)
                    .initial(bool.checked())
                    .onTrue(bool.onTrue())
                    .onFalse(bool.onFalse())
                    .build();
            case Input.Select select -> select(viewer, resolved, label, select);
            case Input.Slider slider -> slider(label, slider);
        };
    }

    private DialogInput text(Component label,
                             Input.Text text) {
        var builder = DialogInput.text(text.key(), label)
                .width(text.width())
                .labelVisible(text.labelVisible())
                .initial(text.value())
                .maxLength(text.maxLength());

        if (text.multiline()) {
            builder.multiline(TextDialogInput.MultilineOptions.create(text.maxLines(), text.height()));
        }

        return builder.build();
    }

    private DialogInput select(Player viewer,
                               ResolvedDialog resolved,
                               Component label,
                               Input.Select select) {
        List<SingleOptionDialogInput.OptionEntry> options = new ArrayList<>(select.options().size());

        select.options().forEach((id, name) -> options.add(SingleOptionDialogInput.OptionEntry.create(
                id,
                line(viewer, resolved, name),
                id.equals(select.selected())
        )));

        return DialogInput.singleOption(select.key(), label, options)
                .width(select.width())
                .labelVisible(select.labelVisible())
                .build();
    }

    private DialogInput slider(Component label,
                               Input.Slider slider) {
        var builder = DialogInput.numberRange(slider.key(), label, (float) slider.min(), (float) slider.max())
                .width(slider.width())
                .initial((float) slider.initial());

        if (slider.step() != null) {
            builder.step(slider.step().floatValue());
        }

        if (slider.labelFormat() != null) {
            builder.labelFormat(slider.labelFormat());
        }

        return builder.build();
    }

    // Buttons

    private List<ActionButton> buttons(Player viewer,
                                       ResolvedDialog resolved,
                                       List<ResolvedDialog.Button> shown,
                                       ClickRoute route) {
        List<ActionButton> buttons = new ArrayList<>(shown.size());

        for (ResolvedDialog.Button button : shown) {
            buttons.add(button(viewer, resolved, button, route));
        }

        return buttons;
    }

    private ActionButton button(Player viewer,
                                ResolvedDialog resolved,
                                ResolvedDialog.Button button,
                                ClickRoute route) {
        Map<String, String> display = resolved.display(button.vars());
        var builder = ActionButton.builder(
                        messenger.renderLine(viewer, button.label(), display, resolved.openTick()))
                .width(button.width());

        Component tooltip = lines(viewer, resolved, button.tooltip(), display, resolved.trimLore());

        if (tooltip != null) {
            builder.tooltip(tooltip);
        }

        DialogAction action = action(resolved, button, route);

        if (action != null) {
            builder.action(action);
        }

        return builder.build();
    }

    private @Nullable DialogAction action(ResolvedDialog resolved,
                                          ResolvedDialog.Button button,
                                          ClickRoute route) {
        if (button.url() != null) {
            if (isWebLink(button.url())) {
                return DialogAction.staticAction(ClickEvent.openUrl(button.url()));
            }

            warn.accept("Button '" + button.name() + "' in GUI '" + resolved.guiId() + "' has a 'url' that isn't "
                    + "an http or https link, ignoring it");
            return null;
        }

        if (button.copy() != null) {
            return DialogAction.staticAction(ClickEvent.copyToClipboard(button.copy()));
        }

        if (button.suggest() != null) {
            return DialogAction.staticAction(ClickEvent.suggestCommand(button.suggest()));
        }

        return route.route(resolved, button);
    }

    private static boolean isWebLink(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";

            return (scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // Text

    private Component line(Player viewer,
                           ResolvedDialog resolved,
                           String text) {
        return messenger.renderLine(viewer, text, resolved.display(), resolved.openTick());
    }

    // Null when nothing is left to show
    private @Nullable Component lines(Player viewer,
                                      ResolvedDialog resolved,
                                      List<String> lines,
                                      Map<String, String> placeholders,
                                      boolean trim) {
        List<Component> shown = Lines.expand(viewer, lines, placeholders, trim).stream()
                .map(text -> messenger.render(text, resolved.openTick()))
                .toList();

        return shown.isEmpty() ? null : Component.join(JoinConfiguration.newlines(), shown);
    }
}