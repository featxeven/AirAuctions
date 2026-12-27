package com.ftxeven.airauctions.core.gui.dialog;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

// copies an item definition of the pack's assets with the 'transformation' that moves and sizes each of its models.
// One per writing of the pack, as it keeps what it read
final class ItemMover {

    private static final int MAX_PARENTS = 16; // of a model

    private final CanvasPack.Folders folders;
    private final Consumer<String> warn;
    private final Map<String, Optional<JsonObject>> read = new HashMap<>();

    ItemMover(CanvasPack.Folders folders,
              Consumer<String> warn) {
        this.folders = folders;
        this.warn = warn;
    }

    // the definition that draws 'placement'. Null when a file it needs is missing or malformed
    @Nullable JsonObject definition(CanvasPack.Placement placement) {
        try {
            return moved(placement);
        } catch (RuntimeException e) {
            warn.accept("The pack's assets for item '" + placement.model().asString() + "' are malformed: "
                    + e.getMessage());
            return null;
        }
    }

    private @Nullable JsonObject moved(CanvasPack.Placement placement) {
        JsonObject original = json("items", placement.model());

        if (original == null || !original.has("model")) {
            warn.accept("The pack's assets have no item definition for '" + placement.model().asString()
                    + "', copy it from the client's jar or your pack");
            return null;
        }

        JsonObject definition = original.deepCopy();
        JsonElement model = definition.get("model");

        if (!move(model, new Matrix4f(), placement)) {
            return null;
        }

        JsonArray models = new JsonArray();
        models.add(model);
        models.add(anchor(placement));

        JsonObject composite = new JsonObject();
        composite.addProperty("type", "minecraft:composite");
        composite.add("models", models);

        definition.add("model", composite);
        definition.addProperty("oversized_in_gui", true);

        return definition;
    }

    // goes along with the item: left at the slot, the client would render all that lies between the two
    private JsonObject anchor(CanvasPack.Placement placement) {
        JsonObject anchor = new JsonObject();
        anchor.addProperty("type", "minecraft:model");
        anchor.addProperty("model", folders.key("anchor").asString());
        anchor.add("transformation", rows(new Matrix4f().translation(travel(placement))));

        return anchor;
    }

    // 'around' is what the nodes above already apply. False when a model is missing
    private boolean move(JsonElement json,
                         Matrix4f around,
                         CanvasPack.Placement placement) {
        if (json instanceof JsonArray array) {
            return array.asList().stream().allMatch(child -> move(child, around, placement));
        }

        if (!(json instanceof JsonObject node)) {
            return true;
        }

        Matrix4f own = transformation(node.get("transformation"));
        Matrix4f inner = around.mul(own, new Matrix4f());

        if (!node.asMap().values().stream().allMatch(child -> move(child, inner, placement))) {
            return false;
        }

        String type = node.get("type") instanceof JsonPrimitive written
                ? written.getAsString().replace("minecraft:", "")
                : "";
        JsonElement named = switch (type) {
            case "model" -> node.get("model");
            case "special" -> node.get("base");
            default -> null;
        };

        if (named == null) {
            return true;
        }

        Matrix4f display = display(Key.key(named.getAsString()));

        if (display == null) {
            warn.accept("The pack's assets are missing the model '" + named.getAsString() + "' or a parent of it");
            return false;
        }

        if (display.determinant() != 0) { // a model flattened to nothing shows nothing anywhere
            node.add("transformation", rows(around.invert(new Matrix4f())
                    .mul(shift(display, placement))
                    .mul(around)
                    .mul(own)));
        }

        return true;
    }

    // how far the middle of the item is from the middle of its slot, in slots. Up is positive
    private static Vector3f travel(CanvasPack.Placement placement) {
        float grown = (placement.size() - CanvasPack.SLOT) / 2f;

        return new Vector3f(
                (placement.dx() + grown) / CanvasPack.SLOT,
                -(placement.dy() + grown) / CanvasPack.SLOT,
                0);
    }

    // The client applies a 'transformation' beneath the model's 'display.gui'. This is what has to go there for the
    // result on screen to be moved to the placement and sized about the middle of the slot
    private static Matrix4f shift(Matrix4f display,
                                  CanvasPack.Placement placement) {
        float scale = placement.size() / (float) CanvasPack.SLOT;

        Vector3f offset = display.getTranslation(new Vector3f())
                .mul(scale - 1)
                .add(travel(placement))
                .mulDirection(display.invert(new Matrix4f()))
                .add(new Vector3f((1 - scale) / 2));

        return new Matrix4f().translation(offset).scale(scale);
    }

    // the 'display.gui' of a model, or of the closest parent with one. Null when a file is missing
    private @Nullable Matrix4f display(Key model) {
        for (int depth = 0; depth < MAX_PARENTS && !model.value().startsWith("builtin/"); depth++) {
            JsonObject json = json("models", model);

            if (json == null) {
                return null;
            }

            if (json.get("display") instanceof JsonObject display && display.get("gui") instanceof JsonObject gui) {
                return new Matrix4f()
                        .translate(vector(gui, "translation", 0).div(CanvasPack.SLOT))
                        .rotateXYZ(vector(gui, "rotation", 0).mul((float) (Math.PI / 180)))
                        .scale(vector(gui, "scale", 1));
            }

            if (!(json.get("parent") instanceof JsonPrimitive parent)) {
                break;
            }

            model = Key.key(parent.getAsString());
        }

        return new Matrix4f();
    }

    // a model or item definition. Null when it isn't there or can't be read
    private @Nullable JsonObject json(String kind,
                                      Key key) {
        return read.computeIfAbsent(kind + ' ' + key.asString(),
                unused -> Optional.ofNullable(folders.json(kind, key))).orElse(null);
    }

    // a 'transformation' as the client takes it: 16 numbers, row by row, or its parts
    private static Matrix4f transformation(@Nullable JsonElement json) {
        if (json instanceof JsonArray array) {
            float[] values = new float[16];

            for (int i = 0; i < values.length; i++) {
                values[i] = array.get(i).getAsFloat();
            }

            return new Matrix4f().set(values).transpose();
        }

        if (!(json instanceof JsonObject parts)) {
            return new Matrix4f();
        }

        return new Matrix4f()
                .translate(vector(parts, "translation", 0))
                .rotate(rotation(parts.get("left_rotation")))
                .scale(vector(parts, "scale", 1))
                .rotate(rotation(parts.get("right_rotation")));
    }

    // '[x, y, z, w]' or '{angle, axis}'
    private static Quaternionf rotation(@Nullable JsonElement json) {
        if (json instanceof JsonArray array) {
            return new Quaternionf(array.get(0).getAsFloat(), array.get(1).getAsFloat(),
                    array.get(2).getAsFloat(), array.get(3).getAsFloat()).normalize();
        }

        return json instanceof JsonObject turn
                ? new Quaternionf().rotationAxis(turn.get("angle").getAsFloat(), vector(turn, "axis", 0))
                : new Quaternionf();
    }

    private static Vector3f vector(JsonObject json,
                                   String key,
                                   float fallback) {
        return json.get(key) instanceof JsonArray array && array.size() == 3
                ? new Vector3f(array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat())
                : new Vector3f(fallback);
    }

    private static JsonArray rows(Matrix4f matrix) {
        JsonArray rows = new JsonArray();

        for (float value : matrix.transpose(new Matrix4f()).get(new float[16])) {
            rows.add(value);
        }

        return rows;
    }
}