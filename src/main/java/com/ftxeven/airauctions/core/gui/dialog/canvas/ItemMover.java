package com.ftxeven.airauctions.core.gui.dialog.canvas;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static com.ftxeven.airauctions.core.gui.config.DialogMetrics.SLOT;

// writes the copies of the pack's item definitions that draw away from their slot, with the 'transformation' that
// moves and sizes each model. One per writing of the pack, as it keeps what it read
final class ItemMover {

    // invisible, and three slots wide: keeps an item's bounds larger than a slot, so that the client draws past it
    static final String ANCHOR_ELEMENTS = """
            {"from": [-16, -16, 8], "to": [-15.9, -15.9, 8.1], "faces": {"north": {"uv": [0, 0, 1, 1], "texture": "#empty"}}},
            {"from": [31.9, 31.9, 8], "to": [32, 32, 8.1], "faces": {"north": {"uv": [0, 0, 1, 1], "texture": "#empty"}}}
            """;

    private static final String ANCHOR = """
            {"textures": {"empty": "%1$s", "particle": "%1$s"}, "elements": [%2$s]}
            """;

    private static final String EMPTY_ITEM = """
            {"model": {"type": "minecraft:empty"}}
            """;

    private static final int MAX_PARENTS = 16; // of a model

    private final PackFolders folders;
    private final Consumer<String> warn;
    private final Map<String, Optional<JsonObject>> cache = new HashMap<>();

    ItemMover(PackFolders folders,
              Consumer<String> warn) {
        this.folders = folders;
        this.warn = warn;
    }

    // what the copies and the counts lean on
    void writeShared() throws IOException {
        Key texture = folders.itemTexture("empty");

        folders.solid(texture, SLOT, SLOT, 0);
        folders.write("models", folders.key("anchor"), ANCHOR.formatted(texture.asString(), ANCHOR_ELEMENTS));
        folders.write("items", folders.key("empty"), EMPTY_ITEM);
    }

    // writes the copy of each model, and returns the names of the positions each one holds
    Map<Key, Set<String>> write(Map<Key, Set<CanvasPack.Position>> wanted) throws IOException {
        Map<Key, Set<String>> written = new HashMap<>();

        for (Map.Entry<Key, Set<CanvasPack.Position>> entry : wanted.entrySet()) {
            Key model = entry.getKey();
            JsonObject definition = definition(model, entry.getValue());

            if (definition != null) {
                folders.write("items", folders.copy(model), definition.toString());
                written.put(model, entry.getValue().stream()
                        .map(CanvasPack.Position::name)
                        .collect(Collectors.toUnmodifiableSet()));
            }
        }

        return Map.copyOf(written);
    }

    // Nodes

    static JsonObject node(String type) {
        JsonObject node = new JsonObject();
        node.addProperty("type", type);
        return node;
    }

    // the case the string at 'index' of the stack's custom model data names, nothing when it names none
    static JsonObject select(int index,
                             JsonArray cases) {
        JsonObject select = node("minecraft:select");
        select.addProperty("property", "minecraft:custom_model_data");
        select.addProperty("index", index);
        select.add("cases", cases);
        select.add("fallback", node("minecraft:empty"));

        return select;
    }

    static JsonObject when(String value,
                           JsonObject model) {
        JsonObject when = new JsonObject();
        when.addProperty("when", value);
        when.add("model", model);

        return when;
    }

    // the 'transformation' that moves something from its slot to 'position', without sizing it
    static JsonArray translation(CanvasPack.Position position) {
        return rows(new Matrix4f().translation(travel(position)));
    }

    // Copies

    // the definition that draws 'model' at whichever of 'positions' the stack names. Null when a file it needs is
    // missing or malformed
    private @Nullable JsonObject definition(Key model,
                                            Collection<CanvasPack.Position> positions) {
        try {
            return positioned(model, positions);
        } catch (RuntimeException e) {
            warn.accept("The pack's assets for item '" + model.asString() + "' are malformed: " + e.getMessage());
            return null;
        }
    }

    private @Nullable JsonObject positioned(Key model,
                                            Collection<CanvasPack.Position> positions) {
        JsonObject original = read("items", model);

        if (original == null || !original.has("model")) {
            warn.accept("The pack's assets have no item definition for '" + model.asString()
                    + "', copy it from the client's jar or your pack");
            return null;
        }

        JsonArray cases = new JsonArray();

        for (CanvasPack.Position position : positions) {
            JsonObject moved = moved(original.get("model"), position);

            if (moved == null) {
                return null;
            }

            cases.add(when(position.name(), moved));
        }

        JsonObject definition = original.deepCopy();
        definition.add("model", select(CanvasPack.POSITION_STRING, cases));
        definition.addProperty("oversized_in_gui", true);

        return definition;
    }

    // the models of a definition at 'position', with the anchor that goes along. Null when a model is missing
    private @Nullable JsonObject moved(JsonElement original,
                                       CanvasPack.Position position) {
        JsonElement model = original.deepCopy();

        if (!move(model, new Matrix4f(), position)) {
            return null;
        }

        JsonArray models = new JsonArray();
        models.add(model);
        models.add(anchor(position));

        JsonObject composite = node("minecraft:composite");
        composite.add("models", models);

        return composite;
    }

    // goes along with the item: left at the slot, the client would render all that lies between the two
    private JsonObject anchor(CanvasPack.Position position) {
        JsonObject anchor = node("minecraft:model");
        anchor.addProperty("model", folders.key("anchor").asString());
        anchor.add("transformation", translation(position));

        return anchor;
    }

    // 'around' is what the nodes above already apply. False when a model is missing
    private boolean move(JsonElement json,
                         Matrix4f around,
                         CanvasPack.Position position) {
        if (json instanceof JsonArray array) {
            return array.asList().stream().allMatch(child -> move(child, around, position));
        }

        if (!(json instanceof JsonObject node)) {
            return true;
        }

        Matrix4f own = transformation(node.get("transformation"));
        Matrix4f inner = around.mul(own, new Matrix4f());

        if (!node.asMap().values().stream().allMatch(child -> move(child, inner, position))) {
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
                    .mul(shift(display, position))
                    .mul(around)
                    .mul(own)));
        }

        return true;
    }

    // Math

    // how far the middle of the item is from the middle of its slot, in slots. Up is positive
    private static Vector3f travel(CanvasPack.Position position) {
        float grown = (position.size() - SLOT) / 2f;

        return new Vector3f(
                (position.dx() + grown) / SLOT,
                -(position.dy() + grown) / SLOT,
                0);
    }

    // The client applies a 'transformation' beneath the model's 'display.gui'. This is what has to go there for the
    // result on screen to be moved to the position and sized about the middle of the slot
    private static Matrix4f shift(Matrix4f display,
                                  CanvasPack.Position position) {
        float scale = position.size() / (float) SLOT;

        Vector3f offset = display.getTranslation(new Vector3f())
                .mul(scale - 1)
                .add(travel(position))
                .mulDirection(display.invert(new Matrix4f()))
                .add(new Vector3f((1 - scale) / 2));

        return new Matrix4f().translation(offset).scale(scale);
    }

    // the 'display.gui' of a model, or of the closest parent with one. Null when a file is missing
    private @Nullable Matrix4f display(Key model) {
        for (int depth = 0; depth < MAX_PARENTS && !model.value().startsWith("builtin/"); depth++) {
            JsonObject json = read("models", model);

            if (json == null) {
                return null;
            }

            if (json.get("display") instanceof JsonObject display && display.get("gui") instanceof JsonObject gui) {
                return new Matrix4f()
                        .translate(vector(gui, "translation", 0).div(SLOT))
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

    private @Nullable JsonObject read(String kind,
                                      Key key) {
        return cache.computeIfAbsent(kind + ' ' + key.asString(),
                unused -> Optional.ofNullable(folders.read(kind, key))).orElse(null);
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