package com.ftxeven.airauctions.core.gui.dialog.canvas;

import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.Grid;
import com.ftxeven.airauctions.core.gui.config.DialogConfig.LayerConfig;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.render.MaterialResolver;
import net.kyori.adventure.key.Key;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.ftxeven.airauctions.core.gui.config.Schemas.*;

// what the pack has to hold for the real items of canvases: the positions each model can be drawn at, and the corners
// a stack count can be at
final class CanvasSurvey {

    private final MaterialResolver materials;
    private final Set<Key> definitions; // every item definition in the assets
    private final Consumer<String> warn;

    private final Map<Key, Set<CanvasPack.Position>> items = new LinkedHashMap<>();
    // by canvas size, then by the number of items the canvas has bodies for
    private final Map<CanvasPack.Size, NavigableMap<Integer, Set<CanvasPack.Corner>>> stacks = new LinkedHashMap<>();

    // one canvas in one of its sizes, and the item bodies it has
    private record Target(CanvasPack.Size size,
                          int slots) {
    }

    // the corners a layer is placed from, the counters of the repeats around it and what warnings call it
    private record Around(Set<CanvasPack.Corner> origins,
                          Map<String, String> counters,
                          String owner) {
    }

    CanvasSurvey(MaterialResolver materials,
                 Set<Key> definitions,
                 Consumer<String> warn) {
        this.materials = materials;
        this.definitions = definitions;
        this.warn = warn;
    }

    Map<Key, Set<CanvasPack.Position>> items() {
        return items;
    }

    Map<CanvasPack.Size, NavigableMap<Integer, Set<CanvasPack.Corner>>> stacks() {
        return stacks;
    }

    void add(String owner, DialogConfig dialog) {
        dialog.body().forEach((name, body) -> {
            int slots = LayerConfig.items(body.layers());

            if (slots == 0) {
                return;
            }

            Around around = new Around(Set.of(new CanvasPack.Corner(0, 0)), Map.of(),
                    owner + ", canvas '" + name + "'");

            for (Props shape : body.tiered().variants()) {
                List<Integer> size = DialogConfig.numbers(shape.get(SIZE));

                if (size.size() == 2) {
                    Target target = new Target(new CanvasPack.Size(size.get(0), size.get(1)), slots);
                    walk(body.layers(), target, 0, around);
                }
            }
        });
    }

    private void walk(Map<String, LayerConfig> layers,
                      Target target,
                      int firstBody,
                      Around around) {
        for (CanvasLayout.Slot slot : CanvasLayout.slots(layers, firstBody)) {
            if (slot.layer().itemsPerCopy() == 0) {
                continue;
            }

            Around inside = new Around(around.origins(), around.counters(),
                    around.owner() + ", layer '" + slot.name() + "'");
            List<Props> shapes = slot.layer().tiered().variants();

            for (int copy = 0; copy < slot.layer().copies(); copy++) {
                for (Props shape : shapes) {
                    visit(slot, shape, copy, target, inside);
                }
            }
        }
    }

    private void visit(CanvasLayout.Slot slot,
                       Props shape,
                       int copy,
                       Target target,
                       Around around) {
        Grid grid = Grid.of(DialogConfig.numbers(shape.get(REPEAT)));

        if (copy >= Grid.sizeOf(grid)) {
            return;
        }

        Map<String, String> counters = new HashMap<>(around.counters());

        if (grid != null) {
            grid.count(counters, copy);
        }

        Function<List<String>, List<Integer>> numbers = values -> values == null
                ? List.of()
                : DialogConfig.numbers(values.stream().map(value -> Grid.fill(value, counters)).toList());

        List<CanvasLayout.Box> boxes = around.origins().stream()
                .map(origin -> CanvasLayout.box(shape, grid, copy, origin.x(), origin.y(), numbers))
                .toList();

        if (LayerFields.drawsItem(shape)) {
            for (Key model : models(shape, around.owner())) {
                Set<CanvasPack.Position> positions = items.computeIfAbsent(model, unused -> new LinkedHashSet<>());

                boxes.forEach(box -> positions.add(
                        CanvasPack.Position.of(box.x(), box.y(), box.width(), target.size(), slot.body(copy))));
            }

            // only an entry's item or an 'amount' can make a stack
            if (shape.is(LayerFields.SOURCE_ITEM) || shape.get(ItemFields.AMOUNT, 1) > 1) {
                Set<CanvasPack.Corner> corners = stacks
                        .computeIfAbsent(target.size(), unused -> new TreeMap<>())
                        .computeIfAbsent(target.slots(), unused -> new LinkedHashSet<>());

                boxes.forEach(box -> corners.add(
                        new CanvasPack.Corner(box.x() + box.width(), box.y() + box.height())));
            }
        }

        Set<CanvasPack.Corner> origins = boxes.stream()
                .map(box -> new CanvasPack.Corner(box.x(), box.y()))
                .collect(Collectors.toCollection(LinkedHashSet::new));

        walk(slot.layer().layers(), target, slot.innerBody(copy), new Around(origins, counters, around.owner()));
    }

    // what a layer's item can be drawn with: the model it names, else those it lists under 'models', else any in the
    // assets
    private Set<Key> models(Props shape, String context) {
        if (namesModel(shape)) {
            String itemModel = shape.get(ItemFields.ITEM_MODEL);
            Key model = itemModel != null
                    ? materials.resolveItemModel(itemModel, context)
                    : materials.model(shape.get(ItemFields.MATERIAL), context);

            return model != null ? Set.of(model) : Set.of();
        }

        List<String> listed = shape.get(LayerFields.MODELS);

        if (listed == null) {
            if (definitions.isEmpty()) {
                warn.accept(context + " can show any item, but the pack's assets have no item definitions");
            }

            return definitions;
        }

        Set<Key> models = new LinkedHashSet<>();

        for (String value : listed) {
            Key model = materials.resolveItemModel(value, context);

            if (model != null) {
                models.add(model);
            } else {
                warn.accept("Invalid model '" + value + "' in " + context);
            }
        }

        return models;
    }

    // whether 'item-model' or 'material' say on load what the item looks like. Every head shares one model
    private static boolean namesModel(Props shape) {
        String model = shape.get(ItemFields.ITEM_MODEL);

        if (model != null) {
            return DialogConfig.literal(model);
        }

        String material = shape.get(ItemFields.MATERIAL);

        return material != null && (MaterialResolver.isHead(material) || DialogConfig.literal(material));
    }
}