package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.config.Schemas.ItemFields;
import com.ftxeven.airauctions.core.gui.config.Schemas.LayerFields;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.message.Lines;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Placeholders;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.event.HoverEventSource;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

// Draws a CANVAS body as one text. Spacing characters move the cursor to each layer along a line, and the lowered
// copies of a font move it down within the line's 9 pixels. What answers the mouse is drawn too, with hitbox glyphs,
// as the client hits a glyph exactly where it is drawn. All of it comes from the fonts the CanvasPack writes. A real
// item can't be text: it is a body of its own under the canvas, whose model the CanvasPack moves up to its layer
final class CanvasRenderer {

    static final int LINE = 9; // the client's line height, and so the hitbox glyph's
    private static final int OBJECT_WIDTH = 8; // <head:...> and <sprite:...>
    private static final int MAX_BODY_WIDTH = 1024;
    private static final int WRAP_SLACK = 18; // keeps the client from wrapping a canvas line

    private final Messenger messenger;
    private final Items items;
    private final CanvasPack pack;
    private final Consumer<String> warn;

    CanvasRenderer(Messenger messenger,
                   Items items,
                   CanvasPack pack,
                   Consumer<String> warn) {
        this.messenger = messenger;
        this.items = items;
        this.pack = pack;
        this.warn = warn;
    }

    // one thing on one line: where it starts, how far it moves the cursor and what it draws
    private record Run(int x,
                       int advance,
                       Component drawn) {
    }

    private record Measured(Component drawn,
                            int width) {
    }

    // a stretch of a line, 'to' not included
    private record Span(int from,
                        int to) {

        private Stream<Span> without(Span other) {
            return Stream.of(new Span(from, Math.min(to, other.from)), new Span(Math.max(from, other.to), to))
                    .filter(left -> left.from < left.to);
        }
    }

    // the canvas being drawn: its lines and item bodies fill up as the layers are painted
    private record Painting(Player viewer,
                            ResolvedDialog dialog,
                            ResolvedDialog.Body.Canvas canvas,
                            DialogBuilder.ClickRoute route,
                            PackFonts fonts,
                            List<List<Run>> lines,
                            NavigableMap<Integer, DialogBody> bodies) {
    }

    // the canvas's text, followed by the bodies of the real items on it
    List<DialogBody> render(Player viewer,
                            ResolvedDialog dialog,
                            ResolvedDialog.Body.Canvas canvas,
                            DialogBuilder.ClickRoute route) {
        PackFonts fonts = pack.fonts();

        if (fonts == null) {
            warn.accept("Canvas '" + canvas.name() + "' in GUI '" + dialog.guiId() + "' can't be drawn as no canvas "
                    + "pack was written, are the pack's assets there?");
            return List.of();
        }

        List<List<Run>> lines = new ArrayList<>();

        for (int i = 0; i < Math.ceilDiv(canvas.height(), LINE); i++) {
            lines.add(new ArrayList<>());
        }

        Painting painting = new Painting(viewer, dialog, canvas, route, fonts, lines, new TreeMap<>());
        List<ResolvedDialog.Layer> layers = canvas.layers();

        for (int i = 0; i < layers.size(); i++) {
            ResolvedDialog.Layer layer = layers.get(i);
            Map<String, String> placeholders = dialog.display(layer.vars());
            ResolvedDialog.Icon icon = layer.icon();
            ItemStack stack = icon != null ? item(painting, layer, icon.look(), placeholders) : null;

            draw(painting, layer, placeholders);

            if (stack != null) {
                DialogBody placed = pack.place(stack, canvas, layer, icon.body(), context(dialog, layer));

                if (placed != null) {
                    painting.bodies().put(icon.body(), placed);
                }
            }

            if (layer.interactive()) {
                cover(painting, layer, layers.subList(i + 1, layers.size()), placeholders, stack);
            }
        }

        Component text = Component.join(JoinConfiguration.newlines(),
                lines.stream().map(runs -> row(runs, canvas.width(), fonts)).toList());

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(text, Math.min(MAX_BODY_WIDTH, canvas.width() + WRAP_SLACK)));

        // each copy in the pack is written for one body, so what isn't showing before the last item leaves a gap
        int last = painting.bodies().isEmpty() ? -1 : painting.bodies().lastKey();

        for (int i = 0; i <= last; i++) {
            DialogBody item = painting.bodies().get(i);
            body.add(item != null ? item : pack.gap());
        }

        return body;
    }

    // the real item of the layer: what it writes itself, on top of the screen's entry's with 'source-item'. Null when
    // it has none to show
    private @Nullable ItemStack item(Painting painting,
                                     ResolvedDialog.Layer layer,
                                     Props look,
                                     Map<String, String> placeholders) {
        ResolvedDialog.Sourced about = look.is(LayerFields.SOURCE_ITEM) ? layer.about() : null;

        if (about == null && look.get(ItemFields.MATERIAL) == null && look.get(ItemFields.ITEM_MODEL) == null) {
            return null;
        }

        ResolvedDialog dialog = painting.dialog();
        String context = context(dialog, layer);

        ItemStack stack = items.build(
                look,
                painting.viewer(),
                placeholders,
                layer.flags(dialog.flagResolver()),
                dialog.trimLore(),
                context,
                dialog.openTick(),
                about != null ? DialogBuilder.stack(items, painting.viewer(), dialog, about, context) : null
        );

        return stack.isEmpty() ? null : stack;
    }

    // what the layer shows as text, under its real item. None of it answers the mouse, which is left to 'cover'
    private void draw(Painting painting,
                      ResolvedDialog.Layer layer,
                      Map<String, String> placeholders) {
        ResolvedDialog dialog = painting.dialog();
        Key font = layer.font() != null ? layer.font() : painting.canvas().font();

        if (layer.glyph() != null && !layer.glyph().isBlank()) {
            Component image = Component.text()
                    .color(NamedTextColor.WHITE)
                    .shadowColor(ShadowColor.none())
                    .append(messenger.renderLine(painting.viewer(), layer.glyph(), placeholders, dialog.openTick()))
                    .build();
            Measured measured = lay(painting, image, font, false, layer.y());

            place(painting, layer.y(), new Run(layer.x(), measured.width(), measured.drawn()));
        }

        int y = layer.y();

        for (String written : layer.text()) {
            for (String part : Placeholders.apply(painting.viewer(), written, placeholders).split("\n", -1)) {
                if (!part.isEmpty()) {
                    Measured line = lay(painting, messenger.render(part, dialog.openTick()), font, false, y);
                    int x = layer.x() + switch (layer.align()) {
                        case LEFT -> 0;
                        case CENTER -> (layer.width() - line.width()) / 2;
                        case RIGHT -> layer.width() - line.width();
                    };

                    place(painting, y, new Run(x, line.width(), line.drawn()));
                }

                y += LINE;
            }
        }
    }

    // the box that answers the mouse, filled with hitbox glyphs. The client takes the last one hit, and a lower line
    // comes after a higher one however early it was painted, so a box leaves out what the boxes painted later take
    private void cover(Painting painting,
                       ResolvedDialog.Layer layer,
                       List<ResolvedDialog.Layer> later,
                       Map<String, String> placeholders,
                       @Nullable ItemStack stack) {
        HoverEventSource<?> hover = hover(painting, layer, placeholders, stack);
        List<ResolvedDialog.Layer> over = later.stream()
                .filter(other -> other.interactive() && layer.overlaps(other))
                .toList();
        Span box = new Span(Math.max(0, layer.x()), Math.min(painting.canvas().width(), layer.x() + layer.width()));

        for (int y : rows(layer, over)) {
            for (Span span : uncovered(box, over, y)) {
                int width = span.to() - span.from();
                Component hit = painting.route().clickable(painting.fonts().hit(width, y), layer);

                place(painting, y, new Run(span.from(), width, hover != null ? hit.hoverEvent(hover) : hit));
            }
        }
    }

    // what hovering the layer shows: its tooltip, its item, or the screen's entry it stands for
    private @Nullable HoverEventSource<?> hover(Painting painting,
                                                ResolvedDialog.Layer layer,
                                                Map<String, String> placeholders,
                                                @Nullable ItemStack stack) {
        ResolvedDialog dialog = painting.dialog();

        if (!layer.tooltip().isEmpty()) {
            return HoverEvent.showText(tooltip(painting.viewer(), dialog, layer.tooltip(), placeholders));
        }

        if (stack != null && layer.hoversItem()) {
            return stack;
        }

        ResolvedDialog.Sourced sourced = layer.sourced();

        return sourced != null
                ? DialogBuilder.stack(items, painting.viewer(), dialog, sourced, context(dialog, layer))
                : null;
    }

    private static String context(ResolvedDialog dialog,
                                  ResolvedDialog.Layer layer) {
        return "GUI '" + dialog.guiId() + "', layer '" + layer.name() + "'";
    }

    // where the box's rows of hitbox glyphs start, each a line tall. They start over wherever a box over it begins or
    // ends, so that leaving that box out takes no more of this one than it has to
    private static Set<Integer> rows(ResolvedDialog.Layer layer,
                                     List<ResolvedDialog.Layer> over) {
        int top = layer.y();
        int bottom = top + layer.height();
        NavigableSet<Integer> edges = new TreeSet<>(List.of(bottom));

        over.forEach(other -> Stream.of(other.y(), other.y() + other.height())
                .filter(edge -> edge > top && edge < bottom)
                .forEach(edges::add));

        Set<Integer> rows = new LinkedHashSet<>();
        int from = top;

        for (int to : edges) {
            for (int y = from; y < to; y += LINE) {
                rows.add(Math.max(top, Math.min(y, to - LINE)));
            }

            from = to;
        }

        return rows;
    }

    // what is left of 'box' on the row at 'y' once the boxes over it have taken theirs
    private static List<Span> uncovered(Span box,
                                        List<ResolvedDialog.Layer> over,
                                        int y) {
        List<Span> left = box.from() < box.to() ? List.of(box) : List.of();

        for (ResolvedDialog.Layer other : over) {
            if (other.y() < y + LINE && other.y() + other.height() > y) {
                Span taken = new Span(other.x(), other.x() + other.width());
                left = left.stream().flatMap(span -> span.without(taken)).toList();
            }
        }

        return left;
    }

    // 'component' as drawn at 'y': its font, and each one a <font> tag names, is swapped for the copy lowered to
    // that height, and measured with that font's widths
    private Measured lay(Painting painting,
                         Component component,
                         Key inherited,
                         boolean bold,
                         int y) {
        PackFonts fonts = painting.fonts();
        Key own = component.style().font();
        Key key = own != null ? own : inherited;

        if (!fonts.has(key)) {
            warn.accept("Font '" + key.asString() + "' isn't in the pack's assets");
        }

        TextDecoration.State state = component.decoration(TextDecoration.BOLD);
        boolean heavy = state == TextDecoration.State.NOT_SET ? bold : state == TextDecoration.State.TRUE;

        int width = switch (component) {
            case TextComponent text -> text.content().codePoints()
                    .map(symbol -> fonts.advance(key, symbol) + (heavy ? 1 : 0))
                    .sum();
            case ObjectComponent ignored -> OBJECT_WIDTH;
            default -> {
                warn.accept("'<lang:...>', '<key:...>' and the like can't be measured, don't use them on a canvas");
                yield 0;
            }
        };

        List<Component> children = new ArrayList<>(component.children().size());

        for (Component child : component.children()) {
            Measured measured = lay(painting, child, key, heavy, y);
            children.add(measured.drawn());
            width += measured.width();
        }

        Component rebuilt = component.children(children);

        return new Measured(rebuilt.style(rebuilt.style().font(fonts.lowered(key, y))), width);
    }

    private void place(Painting painting,
                       int y,
                       Run run) {
        ResolvedDialog.Body.Canvas canvas = painting.canvas();
        int line = Math.floorDiv(y, LINE);

        if (line < 0 || line >= painting.lines().size()
                || run.x() < 0 || run.x() + run.advance() > canvas.width() + 1) {
            warn.accept("A layer of canvas '" + canvas.name() + "' in GUI '" + painting.dialog().guiId()
                    + "' reaches outside its " + canvas.width() + "x" + canvas.height() + ", that part isn't drawn");
            return;
        }

        painting.lines().get(line).add(run);
    }

    // every line ends exactly at the canvas's width, so that the client centers them all alike
    private static Component row(List<Run> runs,
                                 int width,
                                 PackFonts fonts) {
        TextComponent.Builder row = Component.text();
        int cursor = 0;

        for (Run run : runs) {
            row.append(fonts.move(run.x() - cursor)).append(run.drawn());
            cursor = run.x() + run.advance();
        }

        return row.append(fonts.move(width - cursor)).build();
    }

    private Component tooltip(Player viewer,
                              ResolvedDialog dialog,
                              List<String> lines,
                              Map<String, String> placeholders) {
        return Component.join(JoinConfiguration.newlines(),
                Lines.expand(viewer, lines, placeholders, dialog.trimLore()).stream()
                        .map(line -> messenger.render(line, dialog.openTick()))
                        .toList());
    }
}