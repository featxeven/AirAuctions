package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.DialogMetrics;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.dialog.DialogPass.Copy;
import com.ftxeven.airauctions.core.gui.dialog.DialogPass.Spot;
import com.ftxeven.airauctions.core.gui.dialog.canvas.CanvasLayout;
import com.ftxeven.airauctions.core.gui.dialog.canvas.PackFonts;
import com.ftxeven.airauctions.core.message.Lines;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.ftxeven.airauctions.core.gui.config.Schemas.*;

// settles a CANVAS: its size, and every layer where CanvasLayout puts it
final class CanvasResolver {

    private CanvasResolver() {
    }

    static ResolvedDialog.@Nullable Body resolve(DialogConfig.Body body,
                                                 Copy copy,
                                                 DialogPass pass) {
        String name = copy.spot().name();
        List<Integer> size = copy.scope().numbers(copy.props().get(SIZE));

        if (size.size() != 2 || size.get(0) < 1 || size.get(0) > DialogMetrics.MAX_CANVAS_WIDTH || size.get(1) < 1) {
            copy.scope().warn().accept("Canvas '" + name + "' in GUI '" + copy.scope().guiId()
                    + "' needs 'size: [width, height]', the width up to " + DialogMetrics.MAX_CANVAS_WIDTH);
            return null;
        }

        List<ResolvedDialog.Layer> painted = new ArrayList<>();
        paint(body.layers(), copy.spot(), 0, pass, painted);

        return new ResolvedDialog.Body.Canvas(
                name, size.get(0), size.get(1), copy.props().get(FONT, PackFonts.DEFAULT), painted);
    }

    // adds every copy of the layers to the canvas, each before what is inside it
    private static void paint(Map<String, DialogConfig.LayerConfig> layers,
                              Spot parent,
                              int firstBody,
                              DialogPass pass,
                              List<ResolvedDialog.Layer> painted) {
        for (CanvasLayout.Slot slot : CanvasLayout.slots(layers, firstBody)) {
            for (Copy copy : pass.copies(slot.layer().tiered(), parent.child(slot.number(), slot.name()))) {
                if (painted.size() >= DialogConfig.MAX_COPIES) {
                    copy.scope().warn().accept("'" + copy.spot().name() + "' in GUI '" + copy.scope().guiId()
                            + "' takes its canvas past " + DialogConfig.MAX_COPIES + " layers, the rest aren't drawn");
                    return;
                }

                paintCopy(slot, copy, pass, painted);
            }
        }
    }

    private static void paintCopy(CanvasLayout.Slot slot,
                                  Copy copy,
                                  DialogPass pass,
                                  List<ResolvedDialog.Layer> painted) {
        Props props = copy.props();
        Spot spot = copy.spot();
        CanvasLayout.Box box = CanvasLayout.box(
                props, copy.grid(), copy.index(), spot.x(), spot.y(), copy.scope()::numbers);
        Function<String, String> flags = copy.flags(pass.source().flagResolver());

        painted.add(new ResolvedDialog.Layer(
                spot.id(),
                spot.name(),
                box.x(),
                box.y(),
                box.width(),
                box.height(),
                LayerFields.drawsItem(props) ? new ResolvedDialog.Icon(props, slot.body(copy.index())) : null,
                props.get(LayerFields.GLYPH),
                Lines.gate(props.get(TEXT, List.of()), flags),
                props.get(LayerFields.ALIGN, DialogConfig.Align.LEFT),
                props.get(FONT),
                Lines.gate(props.get(TOOLTIP, List.of()), flags),
                props.get(ACTIONS, copy.leftClick()),
                copy.cooldown(),
                copy.cooldownMessage(),
                spot.vars(),
                copy.sourced(),
                spot.about()
        ));

        paint(slot.layer().layers(), spot.at(box.x(), box.y()), slot.innerBody(copy.index()), pass, painted);
    }
}