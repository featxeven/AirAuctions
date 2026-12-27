package com.ftxeven.airauctions.core.gui.dialog.canvas;

import com.ftxeven.airauctions.core.gui.config.DialogConfig.Grid;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.LayerConfig;
import com.ftxeven.airauctions.core.gui.config.Props;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.ftxeven.airauctions.core.gui.config.Schemas.*;

// where the layers of a canvas are. Showing one and writing its pack both ask here, so that they can't drift apart
public final class CanvasLayout {

    // a layer among its siblings, 'firstBody' being the body under the canvas that its first copy takes
    public record Slot(int number,
                       String name,
                       LayerConfig layer,
                       int firstBody) {

        // the body of the item of copy 'copy', taken whether or not it shows
        public int body(int copy) {
            return firstBody + copy * layer.itemsPerCopy();
        }

        // the first body of what is inside copy 'copy'
        public int innerBody(int copy) {
            return body(copy) + (layer.drawsItem() ? 1 : 0);
        }
    }

    public record Box(int x,
                      int y,
                      int width,
                      int height) {
    }

    private CanvasLayout() {
    }

    public static List<Slot> slots(Map<String, LayerConfig> layers, int firstBody) {
        List<Slot> slots = new ArrayList<>(layers.size());
        int body = firstBody;

        for (Map.Entry<String, LayerConfig> entry : layers.entrySet()) {
            LayerConfig layer = entry.getValue();

            slots.add(new Slot(slots.size(), entry.getKey(), layer, body));
            body += layer.copies() * layer.itemsPerCopy();
        }

        return slots;
    }

    // the box of copy 'copy' of a layer written as 'shape', placed from 'originX' and 'originY'. 'numbers' reads fields
    public static Box box(Props shape,
                          @Nullable Grid grid,
                          int copy,
                          int originX,
                          int originY,
                          Function<List<String>, List<Integer>> numbers) {
        List<Integer> at = numbers.apply(shape.get(LayerFields.AT));
        List<Integer> size = numbers.apply(shape.get(SIZE));
        List<Integer> gap = numbers.apply(shape.get(LayerFields.GAP));

        int width = size.size() == 2 ? size.get(0) : 0;
        int height = size.size() == 2 ? size.get(1) : 0;
        int gapX = gap.isEmpty() ? 0 : gap.getFirst();
        int gapY = gap.size() < 2 ? gapX : gap.get(1);
        int column = grid != null ? grid.column(copy) : 0;
        int row = grid != null ? grid.row(copy) : 0;

        return new Box(
                originX + (at.size() == 2 ? at.get(0) : 0) + column * (width + gapX),
                originY + (at.size() == 2 ? at.get(1) : 0) + row * (height + gapY),
                width,
                height);
    }
}