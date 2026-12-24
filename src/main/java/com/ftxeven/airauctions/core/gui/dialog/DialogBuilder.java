package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.config.Schemas.BodyFields;
import com.ftxeven.airauctions.core.gui.config.Schemas.ItemFields;
import com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog.Body;
import com.ftxeven.airauctions.core.gui.dialog.ResolvedDialog.Input;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.gui.render.Lines;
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
import java.util.logging.Logger;

// the counterpart of Items#build: turns a ResolvedDialog into what the client is sent
public final class DialogBuilder {

    private final Messenger messenger;
    private final Items items;
    private final Logger logger;

    public DialogBuilder(Messenger messenger,
                         Items items,
                         Logger logger) {
        this.messenger = messenger;
        this.items = items;
        this.logger = logger;
    }

    @FunctionalInterface
    public interface ClickRoute {

        // the action of 'button' in 'dialog', or null when a click on it needn't reach the server
        @Nullable DialogAction route(ResolvedDialog dialog,
                                     ResolvedDialog.Button button);
    }

    // Null when the dialog can't be shown as it is: a priority tier hid buttons, and what is left doesn't fit the
    // dialog's type
    public @Nullable Dialog build(Player viewer,
                                  DialogSource source,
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
                .body(body(viewer, source, resolved))
                .inputs(inputs(viewer, resolved))
                .build();

        return Dialog.create(factory -> factory.empty().base(base).type(type));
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
            case MULTI_ACTION -> shown.isEmpty()
                    ? unavailable(resolved, "needs at least one button", 0)
                    : DialogType.multiAction(
                    buttons(viewer, resolved, shown, route),
                    resolved.exit() != null ? button(viewer, resolved, resolved.exit(), route) : null,
                    resolved.columns());
        };
    }

    private @Nullable DialogType unavailable(ResolvedDialog resolved,
                                             String need,
                                             int shown) {
        logger.warning("GUI '" + resolved.guiId() + "' has a " + resolved.type() + " dialog that " + need
                + " but shows " + shown + " right now (a priority tier hides some), it can't be shown");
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
                                  DialogSource source,
                                  ResolvedDialog resolved) {
        List<DialogBody> body = new ArrayList<>(resolved.body().size());

        for (Body entry : resolved.body()) {
            switch (entry) {
                case Body.Text text -> {
                    Component message = lines(viewer, resolved, text.lines(), false);

                    if (message != null) {
                        body.add(DialogBody.plainMessage(message, text.width()));
                    }
                }
                case Body.Item item -> {
                    DialogBody built = item(viewer, source, resolved, item);

                    if (built != null) {
                        body.add(built);
                    }
                }
            }
        }

        return body;
    }

    // null when the entry takes its item from the screen, and the screen has none right now
    private @Nullable DialogBody item(Player viewer,
                                      DialogSource source,
                                      ResolvedDialog resolved,
                                      Body.Item entry) {
        String context = "GUI '" + resolved.guiId() + "', body '" + entry.name() + "'";
        String name = entry.fields().get(BodyFields.SOURCE);
        ItemStack sourced = name != null ? sourced(viewer, source, name, resolved.trimLore(), context) : null;

        if (sourced == null && entry.fields().get(ItemFields.MATERIAL) == null) {
            return null;
        }

        // what the entry writes itself goes on top of what the screen drew
        ItemStack stack = items.build(
                entry.fields(),
                viewer,
                resolved.display(),
                resolved.flagResolver(),
                resolved.trimLore(),
                context,
                resolved.openTick(),
                sourced
        );

        var builder = DialogBody.item(stack)
                .showDecorations(entry.showDecorations())
                .showTooltip(entry.showTooltip())
                .width(entry.width())
                .height(entry.height());

        if (entry.description() != null) {
            Component description = lines(viewer, resolved, entry.description().lines(), false);

            if (description != null) {
                builder.description(DialogBody.plainMessage(description, entry.description().width()));
            }
        }

        return builder.build();
    }

    private @Nullable ItemStack sourced(Player viewer,
                                        DialogSource source,
                                        String name,
                                        boolean trimLore,
                                        String context) {
        RenderEntry entry = source.entries().apply(name);

        if (entry == null) {
            return null;
        }

        Items.Resolved resolved = items.resolve(
                entry.template(), viewer, entry.placeholders(), entry.flags(), source.openTick(), entry.baseItem());

        return resolved != null
                ? items.build(resolved, viewer, entry.placeholders(), trimLore, context, source.openTick(), entry.baseItem())
                : null;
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
        var builder = ActionButton.builder(line(viewer, resolved, button.label()))
                .width(button.width());

        Component tooltip = lines(viewer, resolved, button.tooltip(), resolved.trimLore());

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

            logger.warning("Button '" + button.name() + "' in GUI '" + resolved.guiId() + "' has a 'url' that isn't "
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
                                      boolean trim) {
        List<String> expanded = Lines.expand(viewer, lines, resolved.display());
        List<String> shown = trim ? Lines.trim(expanded) : expanded;

        if (shown.isEmpty()) {
            return null;
        }

        return Component.join(
                JoinConfiguration.newlines(),
                shown.stream().map(text -> line(viewer, resolved, text)).toList()
        );
    }
}