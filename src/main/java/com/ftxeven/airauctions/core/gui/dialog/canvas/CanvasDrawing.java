package com.ftxeven.airauctions.core.gui.dialog.canvas;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.key.Key;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;

import static com.ftxeven.airauctions.core.gui.config.DialogMetrics.MAX_STACK;
import static com.ftxeven.airauctions.core.gui.config.DialogMetrics.SLOT;

// the real items of one showing of a canvas, as the bodies that go under its text
public final class CanvasDrawing {

    private final CanvasPack.Written pack;
    private final CanvasPack.Size canvas;
    private final Consumer<String> warn;
    private final NavigableMap<Integer, DialogBody> items = new TreeMap<>();
    private final Map<CanvasPack.Corner, Integer> stacks = new HashMap<>(); // the amount at each corner

    public CanvasDrawing(CanvasPack.Written pack,
                         int width,
                         int height,
                         Consumer<String> warn) {
        this.pack = pack;
        this.canvas = new CanvasPack.Size(width, height);
        this.warn = warn;
    }

    public PackFonts fonts() {
        return pack.fonts();
    }

    // draws 'stack' in 'box' of the canvas, from the 'body'th body under it
    public void item(ItemStack stack,
                     CanvasLayout.Box box,
                     int body,
                     String context) {
        Key model = stack.getData(DataComponentTypes.ITEM_MODEL);

        if (model == null) {
            return;
        }

        String position = CanvasPack.Position.of(box.x(), box.y(), box.width(), canvas, body).name();

        if (!pack.positions().getOrDefault(model, Set.of()).contains(position)) {
            warn.accept(context + " can't draw '" + model.asString() + "' as the pack has no copy for it there: "
                    + "is its item definition in the pack's assets, and is it under the layer's 'models' if it "
                    + "has any?");
            return;
        }

        ItemStack moved = stack.clone();
        moved.setData(DataComponentTypes.ITEM_MODEL, pack.folders().copy(model));
        moved.setData(DataComponentTypes.CUSTOM_MODEL_DATA,
                naming(moved.getData(DataComponentTypes.CUSTOM_MODEL_DATA), position));
        items.put(body, slot(moved));

        if (stack.getAmount() > 1) {
            stacks.put(new CanvasPack.Corner(box.x() + box.width(), box.y() + box.height()), stack.getAmount());
        }
    }

    // in order. Each copy in the pack is written for one body, so what isn't showing before the end leaves a gap
    public List<DialogBody> bodies() {
        int end = items.isEmpty() ? 0 : items.lastKey() + 1;

        // the counts take the first body past the items that the pack has them written for
        Map.Entry<Integer, Map<CanvasPack.Corner, Integer>> counts = stacks.isEmpty() ? null : pack.counts()
                                                                                               .getOrDefault(canvas, Collections.emptyNavigableMap())
                                                                                               .tailMap(end, true)
                                                                                               .entrySet()
                                                                                               .stream()
                                                                                               .filter(entry -> entry.getValue().keySet().containsAll(stacks.keySet()))
                                                                                               .findFirst()
                                                                                               .orElse(null);

        if (counts != null) {
            end = counts.getKey();
        }

        List<DialogBody> bodies = new ArrayList<>(end + 1);

        for (int i = 0; i < end; i++) {
            DialogBody item = items.get(i);
            bodies.add(item != null ? item : gap());
        }

        if (counts != null) {
            bodies.add(count(counts.getKey(), counts.getValue()));
        }

        return bodies;
    }

    private DialogBody gap() {
        ItemStack stack = new ItemStack(Material.PAPER);
        stack.setData(DataComponentTypes.ITEM_MODEL, pack.folders().key("empty"));

        return slot(stack);
    }

    // every count of the canvas as one item, which names the digits shown at each corner
    private DialogBody count(int body,
                             Map<CanvasPack.Corner, Integer> corners) {
        String[] digits = new String[corners.size() * CanvasPack.COUNT_PLACES];
        Arrays.fill(digits, "");

        stacks.forEach((corner, amount) -> {
            int units = corners.get(corner) * CanvasPack.COUNT_PLACES;
            int shown = Math.min(amount, MAX_STACK);

            digits[units] = String.valueOf(shown % 10);

            if (shown >= 10) {
                digits[units + 1] = String.valueOf(shown / 10);
            }
        });

        ItemStack stack = new ItemStack(Material.PAPER);
        stack.setData(DataComponentTypes.ITEM_MODEL, pack.folders().count(canvas, body));
        stack.setData(DataComponentTypes.CUSTOM_MODEL_DATA,
                CustomModelData.customModelData().addStrings(List.of(digits)).build());

        return slot(stack);
    }

    // the item's own custom model data, which its copy still reads, plus the name of the position to draw it at
    private static CustomModelData naming(@Nullable CustomModelData own,
                                          String position) {
        CustomModelData.Builder data = CustomModelData.customModelData();
        List<String> strings = new ArrayList<>();

        if (own != null) {
            data.addFloats(own.floats()).addFlags(own.flags()).addColors(own.colors());
            own.strings().stream().limit(CanvasPack.POSITION_STRING).forEach(strings::add);
        }

        while (strings.size() < CanvasPack.POSITION_STRING) {
            strings.add("");
        }

        strings.add(position);

        return data.addStrings(strings).build();
    }

    private static DialogBody slot(ItemStack stack) {
        // anything the slot itself draws would stay below the canvas
        return DialogBody.item(stack)
                .showDecorations(false)
                .showTooltip(false)
                .width(SLOT)
                .height(SLOT)
                .build();
    }
}