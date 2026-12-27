package com.ftxeven.airauctions.core.gui.dialog.canvas;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.kyori.adventure.key.Key;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

import static com.ftxeven.airauctions.core.gui.config.DialogMetrics.SLOT;

// writes what draws stack counts: the default font's digits and their shadows, a model for each digit of each place,
// laid out in a slot the way an inventory does, and the definitions that draw every count of a canvas at once
final class StackCounts {

    private static final String DIGIT = """
            {"gui_light": "front", "textures": {"empty": "%1$s", "particle": "%1$s", "digits": "%2$s"}, "elements": [
              {"from": [%3$s, %4$s, 8], "to": [%5$s, %6$s, 8], "faces": {"south": {"uv": [%7$s, 0, %8$s, %9$s], "texture": "#digits"}}},
              %10$s]}
            """;

    private static final int DIGITS = 10;
    private static final float UV = 16; // a texture's size in a model's own units

    private StackCounts() {
    }

    // returns the number each corner has in the definitions, by canvas size and body
    static Map<CanvasPack.Size, NavigableMap<Integer, Map<CanvasPack.Corner, Integer>>> write(
            PackFolders folders,
            PackFonts.Digits digits,
            Map<CanvasPack.Size, NavigableMap<Integer, Set<CanvasPack.Corner>>> wanted,
            Consumer<String> warn) throws IOException {
        if (wanted.isEmpty()) {
            return Map.of();
        }

        if (digits == null) {
            warn.accept("Stack counts need a 'bitmap' provider with every digit in the default font, none are drawn");
            return Map.of();
        }

        writeDigits(folders, digits);

        Map<CanvasPack.Size, NavigableMap<Integer, Map<CanvasPack.Corner, Integer>>> written = new HashMap<>();

        for (Map.Entry<CanvasPack.Size, NavigableMap<Integer, Set<CanvasPack.Corner>>> sized : wanted.entrySet()) {
            CanvasPack.Size size = sized.getKey();
            NavigableMap<Integer, Map<CanvasPack.Corner, Integer>> bodies = new TreeMap<>();

            for (Map.Entry<Integer, Set<CanvasPack.Corner>> entry : sized.getValue().entrySet()) {
                int body = entry.getKey();
                Map<CanvasPack.Corner, Integer> numbers = new HashMap<>();
                List<CanvasPack.Position> positions = new ArrayList<>();

                for (CanvasPack.Corner corner : entry.getValue()) {
                    numbers.put(corner, positions.size());
                    // placed as a slot that shares its bottom right corner with the item
                    positions.add(CanvasPack.Position.of(corner.x() - SLOT, corner.y() - SLOT, SLOT, size, body));
                }

                folders.write("items", folders.count(size, body), definition(folders, positions).toString());
                bodies.put(body, Map.copyOf(numbers));
            }

            written.put(size, Collections.unmodifiableNavigableMap(bodies));
        }

        return Map.copyOf(written);
    }

    // the stack names the digits of each position, in the order given, and a place it names none for draws nothing
    private static JsonObject definition(PackFolders folders,
                                         List<CanvasPack.Position> positions) {
        JsonArray places = new JsonArray();

        for (CanvasPack.Position position : positions) {
            JsonArray transformation = ItemMover.translation(position);

            for (int place = 0; place < CanvasPack.COUNT_PLACES; place++) {
                JsonArray cases = new JsonArray();

                for (int digit = firstDigit(place); digit < DIGITS; digit++) {
                    JsonObject model = ItemMover.node("minecraft:model");
                    model.addProperty("model", folders.key(model(place, digit)).asString());
                    model.add("transformation", transformation);
                    cases.add(ItemMover.when(String.valueOf(digit), model));
                }

                places.add(ItemMover.select(places.size(), cases));
            }
        }

        JsonObject composite = ItemMover.node("minecraft:composite");
        composite.add("models", places);

        JsonObject definition = new JsonObject();
        definition.add("model", composite);
        definition.addProperty("oversized_in_gui", true);

        return definition;
    }

    private static void writeDigits(PackFolders folders,
                                    PackFonts.Digits digits) throws IOException {
        int height = digits.height();
        // texture pixels per screen pixel, for fonts finer than the client's
        int scale = Math.max(1, Math.ceilDiv(digits.cells().getFirst().getHeight(), height));
        int cellWidth = digits.advance() * scale;
        int cellHeight = (height + 1) * scale; // the shadow is a pixel lower

        BufferedImage strip = new BufferedImage(
                powerOfTwo(DIGITS * cellWidth), powerOfTwo(cellHeight), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = strip.createGraphics();

        for (int digit = 0; digit < DIGITS; digit++) {
            BufferedImage glyph = digits.cells().get(digit);
            int width = glyph.getWidth() * height * scale / glyph.getHeight();
            int left = digit * cellWidth;

            graphics.drawImage(shadow(glyph), left + scale, scale, width, height * scale, null);
            graphics.drawImage(glyph, left, 0, width, height * scale, null);
        }

        graphics.dispose();

        Key texture = folders.itemTexture("digits");
        folders.image(texture, strip);

        String empty = folders.itemTexture("empty").asString();
        float right = cellWidth * UV / strip.getWidth();
        float bottom = cellHeight * UV / strip.getHeight();

        for (int place = 0; place < CanvasPack.COUNT_PLACES; place++) {
            // an inventory ends a count one pixel past the slot
            int left = SLOT + 1 - (place + 1) * digits.advance();

            for (int digit = firstDigit(place); digit < DIGITS; digit++) {
                folders.write("models", folders.key(model(place, digit)), DIGIT.formatted(
                        empty, texture.asString(),
                        left, digits.ascent() - height - 1,
                        left + digits.advance(), digits.ascent(),
                        digit * right, (digit + 1) * right, bottom,
                        ItemMover.ANCHOR_ELEMENTS));
            }
        }
    }

    // the client's text shadow: a quarter of each color
    private static BufferedImage shadow(BufferedImage glyph) {
        BufferedImage shadow = new BufferedImage(glyph.getWidth(), glyph.getHeight(), BufferedImage.TYPE_INT_ARGB);

        for (int x = 0; x < glyph.getWidth(); x++) {
            for (int y = 0; y < glyph.getHeight(); y++) {
                int argb = glyph.getRGB(x, y);
                shadow.setRGB(x, y, argb & 0xFF000000 | (argb & 0x00FCFCFC) >>> 2);
            }
        }

        return shadow;
    }

    // a count never starts with a zero
    private static int firstDigit(int place) {
        return place == 0 ? 0 : 1;
    }

    private static String model(int place, int digit) {
        return "digit/" + place + "_" + digit;
    }

    private static int powerOfTwo(int size) {
        return Integer.highestOneBit(Math.max(1, size - 1)) << 1;
    }
}