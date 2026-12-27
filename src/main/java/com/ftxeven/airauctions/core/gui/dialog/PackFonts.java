package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.message.Placeholders;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.ShadowColor;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

// The fonts of one writing of the pack: a copy of every font in the assets for each of the 9 pixels of a line, the
// characters that move the cursor and the glyphs that answer the mouse, with the widths the client gives each
final class PackFonts {

    static final Key DEFAULT = Key.key("minecraft", "default");

    private static final int SPACING_SIZES = 11; // 1 to 1024 pixels, in powers of two
    private static final int HITBOX_SIZES = 8;   // 1 to 128
    private static final char BACKWARD = '\uE000';
    private static final char FORWARD = '\uE020';
    private static final char HITBOX = '\uE000';
    private static final int BASELINE = 7;
    private static final int MISSING_ADVANCE = 6; // the client's box for a character a font lacks
    private static final int MAX_REFERENCES = 8;

    private final CanvasPack.Folders folders;
    private final Consumer<String> warn;
    private final Map<Key, Map<Integer, Integer>> advances = new HashMap<>();

    private PackFonts(CanvasPack.Folders folders, Consumer<String> warn) {
        this.folders = folders;
        this.warn = warn;
    }

    static PackFonts write(CanvasPack.Folders folders, Consumer<String> warn) throws IOException {
        PackFonts fonts = new PackFonts(folders, warn);
        fonts.writeSpacing();
        fonts.writeHitbox();

        for (Key font : folders.sources("font")) {
            fonts.writeCopies(font);
        }

        return fonts;
    }

    // Showing

    boolean has(Key font) {
        return advances.containsKey(font);
    }

    int advance(Key font, int symbol) {
        return symbol == Placeholders.BREAK
                ? 0
                : advances.getOrDefault(font, Map.of()).getOrDefault(symbol, MISSING_ADVANCE);
    }

    // the copy of 'font' that draws at 'y'
    Key lowered(Key font, int y) {
        return copy(font, Math.floorMod(y, CanvasRenderer.LINE));
    }

    Component move(int pixels) {
        if (pixels == 0) {
            return Component.empty();
        }

        char base = pixels < 0 ? BACKWARD : FORWARD;
        StringBuilder moves = new StringBuilder();
        split(Math.abs(pixels), SPACING_SIZES, n -> moves.append((char) (base + n)));

        return Component.text(moves.toString()).font(folders.key("spacing"));
    }

    // 'width' pixels that answer the mouse on the row at 'y'. A glyph advances one pixel more than it covers
    Component hit(int width, int y) {
        Key font = folders.key("hitbox_" + Math.floorMod(y, CanvasRenderer.LINE));
        Component back = move(-1);
        TextComponent.Builder row = Component.text().shadowColor(ShadowColor.none());

        split(width, HITBOX_SIZES, n -> row
                .append(Component.text((char) (HITBOX + n)).font(font))
                .append(back));

        return row.build();
    }

    // Writing

    private void writeSpacing() throws IOException {
        JsonObject steps = new JsonObject();

        for (int n = 0; n < SPACING_SIZES; n++) {
            steps.addProperty(String.valueOf((char) (BACKWARD + n)), -(1 << n));
            steps.addProperty(String.valueOf((char) (FORWARD + n)), 1 << n);
        }

        JsonObject space = new JsonObject();
        space.addProperty("type", "space");
        space.add("advances", steps);
        save(folders.key("spacing"), List.of(space));
    }

    private void writeHitbox() throws IOException {
        for (int n = 0; n < HITBOX_SIZES; n++) {
            // counts towards the width, but is too faint for the client to draw
            folders.texture(folders.key("hit_" + n), 1 << n, CanvasRenderer.LINE, 0x01FFFFFF);
        }

        for (int shift = 0; shift < CanvasRenderer.LINE; shift++) {
            List<JsonObject> providers = new ArrayList<>(HITBOX_SIZES);

            for (int n = 0; n < HITBOX_SIZES; n++) {
                JsonArray chars = new JsonArray();
                chars.add(String.valueOf((char) (HITBOX + n)));

                JsonObject glyph = new JsonObject();
                glyph.addProperty("type", "bitmap");
                glyph.addProperty("file", folders.key("hit_" + n).asString() + ".png");
                glyph.addProperty("height", CanvasRenderer.LINE);
                glyph.addProperty("ascent", BASELINE - shift);
                glyph.add("chars", chars);
                providers.add(glyph);
            }

            save(folders.key("hitbox_" + shift), providers);
        }
    }

    private void writeCopies(Key font) throws IOException {
        List<JsonObject> providers = new ArrayList<>();
        Map<Integer, Integer> widths = new HashMap<>();

        try {
            collect(font, providers, widths, 0);

            // a plugin's default.json only adds to the client's, so it needn't list the vanilla letters
            if (font.equals(DEFAULT)) {
                collect(Key.key("include/space"), providers, widths, 0);
                collect(Key.key("include/default"), providers, widths, 0);
            }
        } catch (RuntimeException e) {
            warn.accept("Font '" + font.asString() + "' in the pack's assets is malformed: " + e.getMessage());
            return;
        }

        if (providers.isEmpty()) {
            return;
        }

        for (int shift = 0; shift < CanvasRenderer.LINE; shift++) {
            List<JsonObject> lowered = new ArrayList<>(providers.size());

            for (JsonObject provider : providers) {
                JsonObject copy = provider.deepCopy();

                if (copy.has("ascent")) {
                    copy.addProperty("ascent", copy.get("ascent").getAsInt() - shift);
                }

                lowered.add(copy);
            }

            save(copy(font, shift), lowered);
        }

        advances.put(font, widths);
    }

    // the providers of 'font' that can be measured and lowered, references followed. The first one holding a
    // character is the one the client draws it with
    private void collect(Key font,
                         List<JsonObject> providers,
                         Map<Integer, Integer> widths,
                         int depth) {
        JsonObject json = folders.json("font", font);

        if (json == null || depth > MAX_REFERENCES) {
            warn.accept("The pack's assets have no readable font '" + font.asString() + "'");
            return;
        }

        for (JsonElement element : json.getAsJsonArray("providers")) {
            JsonObject provider = element.getAsJsonObject().deepCopy();
            provider.remove("filter"); // a canvas draws the same whatever the client's font settings

            switch (provider.get("type").getAsString().replace("minecraft:", "")) {
                case "reference" -> collect(Key.key(provider.get("id").getAsString()), providers, widths, depth + 1);
                case "space" -> {
                    provider.getAsJsonObject("advances").asMap().forEach((symbol, width) ->
                            widths.putIfAbsent(symbol.codePointAt(0), Math.round(width.getAsFloat())));
                    providers.add(provider);
                }
                case "bitmap" -> {
                    if (measure(provider, widths)) {
                        providers.add(provider);
                    }
                }
                case "unihex" -> {
                    // can't be lowered
                }
                default -> warn.accept("Font '" + font.asString() + "' has a provider a canvas can't measure, "
                        + "only 'bitmap', 'space' and 'reference' work");
            }
        }
    }

    // each glyph as the client measures it: up to its rightmost pixel that isn't fully transparent
    private boolean measure(JsonObject provider, Map<Integer, Integer> widths) {
        Key file = Key.key(provider.get("file").getAsString());
        BufferedImage image = image(file);

        if (image == null) {
            warn.accept("The pack's assets have no font texture '" + file.asString() + "'");
            return false;
        }

        JsonArray chars = provider.getAsJsonArray("chars");
        int width = image.getWidth() / (int) chars.get(0).getAsString().codePoints().count();
        int height = image.getHeight() / chars.size();
        float scale = (provider.has("height") ? provider.get("height").getAsInt() : 8) / (float) height;

        for (int row = 0; row < chars.size(); row++) {
            int[] symbols = chars.get(row).getAsString().codePoints().toArray();

            for (int column = 0; column < symbols.length; column++) {
                if (symbols[column] != 0) {
                    int drawn = drawnWidth(image, column * width, row * height, width, height);
                    widths.putIfAbsent(symbols[column], (int) (0.5 + drawn * scale) + 1);
                }
            }
        }

        return true;
    }

    private static int drawnWidth(BufferedImage image, int left, int top, int width, int height) {
        for (int x = width - 1; x >= 0; x--) {
            for (int y = 0; y < height; y++) {
                if (image.getRGB(left + x, top + y) >>> 24 != 0) {
                    return x + 1;
                }
            }
        }

        return 0;
    }

    private @Nullable BufferedImage image(Key file) {
        try {
            return ImageIO.read(folders.source("textures", file, "").toFile());
        } catch (IOException e) {
            return null;
        }
    }

    private Key copy(Key font, int shift) {
        return folders.key(font.namespace() + "/" + font.value() + "_" + shift);
    }

    private void save(Key key, List<JsonObject> providers) throws IOException {
        JsonArray array = new JsonArray();
        providers.forEach(array::add);

        JsonObject font = new JsonObject();
        font.add("providers", array);
        folders.save("font", key, ".json", font.toString().getBytes(StandardCharsets.UTF_8));
    }

    // 'amount' as powers of two, the largest first
    private static void split(int amount, int sizes, IntConsumer power) {
        for (int n = sizes - 1; n >= 0; n--) {
            for (; amount >= 1 << n; amount -= 1 << n) {
                power.accept(n);
            }
        }
    }
}