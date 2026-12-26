package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.Fonts;
import com.ftxeven.airauctions.core.gui.render.Items;
import com.ftxeven.airauctions.core.message.Lines;
import com.ftxeven.airauctions.core.message.Messenger;
import com.ftxeven.airauctions.core.message.Placeholders;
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
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

// Draws a CANVAS body as one text. Spacing characters move the cursor to each layer along a line, and the lowered
// copies of a font move it down within the line's 9 pixels. What answers the mouse is drawn too, with the invisible
// hitbox glyph, as the client hits a glyph exactly where it is drawn. All of it comes from guis/.fonts/
final class CanvasRenderer {

    private static final int LINE = 9; // the client's line height, and so the hitbox glyph's
    private static final int OBJECT_WIDTH = 8; // <head:...> and <sprite:...>

    private final Messenger messenger;
    private final Items items;
    private final Supplier<Fonts> fonts;
    private final Consumer<String> warn;

    CanvasRenderer(Messenger messenger,
                   Items items,
                   Supplier<Fonts> fonts,
                   Consumer<String> warn) {
        this.messenger = messenger;
        this.items = items;
        this.fonts = fonts;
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

    // the canvas being drawn: its lines fill up as the layers are painted
    private record Painting(Player viewer,
                            ResolvedDialog dialog,
                            ResolvedDialog.Body.Canvas canvas,
                            DialogBuilder.ClickRoute route,
                            Fonts fonts,
                            Fonts.Spacing spacing,
                            List<List<Run>> lines) {
    }

    Component render(Player viewer,
                     ResolvedDialog dialog,
                     ResolvedDialog.Body.Canvas canvas,
                     DialogBuilder.ClickRoute route) {
        Fonts current = fonts.get();
        Fonts.Spacing spacing = current.spacing();

        if (spacing == null) {
            return Component.empty(); // refused on load
        }

        List<List<Run>> lines = new ArrayList<>();

        for (int i = 0; i < Math.ceilDiv(canvas.height(), LINE); i++) {
            lines.add(new ArrayList<>());
        }

        Painting painting = new Painting(viewer, dialog, canvas, route, current, spacing, lines);
        List<ResolvedDialog.Layer> layers = canvas.layers();

        for (int i = 0; i < layers.size(); i++) {
            ResolvedDialog.Layer layer = layers.get(i);
            Map<String, String> placeholders = dialog.display(layer.vars());

            draw(painting, layer, placeholders);

            if (layer.interactive()) {
                cover(painting, layer, layers.subList(i + 1, layers.size()), placeholders);
            }
        }

        return Component.join(JoinConfiguration.newlines(),
                lines.stream().map(runs -> row(runs, canvas.width(), spacing)).toList());
    }

    // what the layer shows. None of it answers the mouse, which is left to 'cover'
    private void draw(Painting painting,
                      ResolvedDialog.Layer layer,
                      Map<String, String> placeholders) {
        ResolvedDialog dialog = painting.dialog();
        Key font = layer.font() != null ? layer.font() : painting.canvas().font();

        if (layer.glyph() != null && !layer.glyph().isBlank()) {
            Component glyph = Component.text()
                    .color(NamedTextColor.WHITE)
                    .shadowColor(ShadowColor.none())
                    .append(messenger.renderLine(painting.viewer(), layer.glyph(), placeholders, dialog.openTick()))
                    .build();

            // a glyph moves the cursor one pixel past what it shows
            place(painting, layer.y(), new Run(layer.x(), layer.width() + 1,
                    lay(painting, glyph, font, false, layer.y()).drawn()));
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
                       Map<String, String> placeholders) {
        Fonts.Hitbox hitbox = painting.fonts().hitbox();

        if (hitbox == null) {
            return; // refused on load
        }

        HoverEventSource<?> hover = hover(painting, layer, placeholders);
        List<ResolvedDialog.Layer> over = later.stream()
                .filter(other -> other.interactive() && layer.overlaps(other))
                .toList();
        Span box = new Span(Math.max(0, layer.x()), Math.min(painting.canvas().width(), layer.x() + layer.width()));

        for (int y : rows(layer, over)) {
            for (Span span : uncovered(box, over, y)) {
                int width = span.to() - span.from();
                Component hit = painting.route().clickable(hitRow(painting, hitbox, width, y), layer);

                place(painting, y, new Run(span.from(), width, hover != null ? hit.hoverEvent(hover) : hit));
            }
        }
    }

    // what hovering the layer shows: its tooltip, or the screen's entry it stands for
    private @Nullable HoverEventSource<?> hover(Painting painting,
                                                ResolvedDialog.Layer layer,
                                                Map<String, String> placeholders) {
        ResolvedDialog dialog = painting.dialog();

        if (!layer.tooltip().isEmpty()) {
            return HoverEvent.showText(tooltip(painting.viewer(), dialog, layer.tooltip(), placeholders));
        }

        ResolvedDialog.Sourced sourced = layer.sourced();

        return sourced != null
                ? DialogBuilder.stack(items, painting.viewer(), dialog, sourced,
                "GUI '" + dialog.guiId() + "', layer '" + layer.name() + "'")
                : null;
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

    // 'width' pixels of the hitbox glyph. The last one steps back, so that it ends exactly there
    private Component hitRow(Painting painting,
                             Fonts.Hitbox hitbox,
                             int width,
                             int y) {
        Fonts.Font font = declared(painting.fonts(), hitbox.font());
        int advance = font.advance(hitbox.glyph().codePointAt(0));
        Key key = lowered(font, y);
        int rest = width % advance;

        TextComponent.Builder row = Component.text()
                .shadowColor(ShadowColor.none())
                .append(Component.text(hitbox.glyph().repeat(width / advance)).font(key));

        if (rest > 0) {
            row.append(painting.spacing().move(rest - advance))
                    .append(Component.text(hitbox.glyph()).font(key));
        }

        return row.build();
    }

    // 'component' as drawn at 'y': its font, and each one a <font> tag names, is swapped for the copy lowered to
    // that height, and measured with that font's widths
    private Measured lay(Painting painting,
                         Component component,
                         Key inherited,
                         boolean bold,
                         int y) {
        Key own = component.style().font();
        Key key = own != null ? own : inherited;
        Fonts.Font font = declared(painting.fonts(), key);

        TextDecoration.State state = component.decoration(TextDecoration.BOLD);
        boolean heavy = state == TextDecoration.State.NOT_SET ? bold : state == TextDecoration.State.TRUE;

        int width = switch (component) {
            case TextComponent text -> text.content().codePoints()
                    .map(symbol -> font.advance(symbol) + (heavy ? 1 : 0))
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

        return new Measured(rebuilt.style(rebuilt.style().font(lowered(font, y))), width);
    }

    private Fonts.Font declared(Fonts all,
                                Key key) {
        Fonts.Font font = all.get(key);

        if (font != null) {
            return font;
        }

        warn.accept("Font '" + key.asString() + "' isn't declared in guis/.fonts/, its widths are guessed");
        return new Fonts.Font(key, null, Fonts.DEFAULT_ADVANCE, Map.of());
    }

    private Key lowered(Fonts.Font font,
                        int y) {
        Key key = font.lowered(Math.floorMod(y, LINE));

        if (key != null) {
            return key;
        }

        warn.accept("Font '" + font.key().asString() + "' has no 'shifted' copies in guis/.fonts/, "
                + "so it can only draw on multiples of 9 pixels");
        return font.key();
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
                                 Fonts.Spacing spacing) {
        TextComponent.Builder row = Component.text();
        int cursor = 0;

        for (Run run : runs) {
            row.append(spacing.move(run.x() - cursor)).append(run.drawn());
            cursor = run.x() + run.advance();
        }

        return row.append(spacing.move(width - cursor)).build();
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