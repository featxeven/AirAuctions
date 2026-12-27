package com.ftxeven.airauctions.core.gui.dialog.canvas;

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
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

import static com.ftxeven.airauctions.core.gui.config.DialogMetrics.LINE;
import static com.ftxeven.airauctions.core.gui.config.DialogMetrics.MAX_WIDTH;

// The fonts of one writing of the pack: a copy of every font in the assets for each pixel of a line, the characters
// that move the cursor and the glyphs that answer the mouse, with the widths the client gives each
public final class PackFonts {

    public static final Key DEFAULT = Key.key("minecraft", "default");

    // the client's own part of the default font, so that a plugin's default.json needn't list the vanilla letters
    private static final List<Key> VANILLA = List.of(Key.key("include/space"), Key.key("include/default"));

    // powers of two: moves of 1 to MAX_WIDTH pixels, hitboxes of 1 to 128
    private static final int SPACING_SIZES = Integer.numberOfTrailingZeros(MAX_WIDTH) + 1;
    private static final int HITBOX_SIZES = 8;

    private static final char BACKWARD = '\uE000';
    private static final char FORWARD = '\uE020';
    private static final char HITBOX = '\uE000';
    private static final int BASELINE = 7;
    private static final int BITMAP_HEIGHT = 8; // of a provider that writes none
    private static final int MISSING_ADVANCE = 6; // the client's box for a character a font lacks

    // the default font's digits, '0' first: their cells in its texture, and how the client lays one out
    record Digits(List<BufferedImage> cells,
                  int height,
                  int ascent,
                  int advance) {
    }

    // a bitmap provider's texture, cut into one cell per character
    private record Sheet(BufferedImage image,
                         List<int[]> rows,
                         int width,
                         int height) {

        private void forEach(BiConsumer<Integer, BufferedImage> glyph) {
            for (int row = 0; row < rows.size(); row++) {
                int[] symbols = rows.get(row);

                for (int column = 0; column < symbols.length; column++) {
                    if (symbols[column] != 0) {
                        glyph.accept(symbols[column], image.getSubimage(column * width, row * height, width, height));
                    }
                }
            }
        }
    }

    private final PackFolders folders;
    private final Consumer<String> warn;
    private final Map<Key, Map<Integer, Integer>> advances = new HashMap<>();
    private @Nullable Digits digits;

    private PackFonts(PackFolders folders, Consumer<String> warn) {
        this.folders = folders;
        this.warn = warn;
    }

    static PackFonts write(PackFolders folders, Consumer<String> warn) throws IOException {
        PackFonts fonts = new PackFonts(folders, warn);
        fonts.writeSpacing();
        fonts.writeHitbox();

        for (Key font : folders.sources("font")) {
            fonts.writeCopies(font);
        }

        return fonts;
    }

    // Showing

    public boolean has(Key font) {
        return advances.containsKey(font);
    }

    public int advance(Key font, int symbol) {
        return symbol == Placeholders.BREAK
                ? 0
                : advances.getOrDefault(font, Map.of()).getOrDefault(symbol, MISSING_ADVANCE);
    }

    // the copy of 'font' that draws at 'y'
    public Key lowered(Key font, int y) {
        return copy(font, Math.floorMod(y, LINE));
    }

    public Component move(int pixels) {
        if (pixels == 0) {
            return Component.empty();
        }

        char base = pixels < 0 ? BACKWARD : FORWARD;
        StringBuilder moves = new StringBuilder();
        split(Math.abs(pixels), SPACING_SIZES, n -> moves.append((char) (base + n)));

        return Component.text(moves.toString()).font(folders.key("spacing"));
    }

    // 'width' pixels that answer the mouse on the row at 'y'. A glyph advances one pixel more than it covers
    public Component hit(int width, int y) {
        Key font = folders.key("hitbox_" + Math.floorMod(y, LINE));
        Component back = move(-1);
        TextComponent.Builder row = Component.text().shadowColor(ShadowColor.none());

        split(width, HITBOX_SIZES, n -> row
                .append(Component.text((char) (HITBOX + n)).font(font))
                .append(back));

        return row.build();
    }

    // null when the default font has none that can be used
    @Nullable Digits digits() {
        return digits;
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
            folders.solid(folders.key("hit_" + n), 1 << n, LINE, 0x01FFFFFF);
        }

        for (int shift = 0; shift < LINE; shift++) {
            List<JsonObject> providers = new ArrayList<>(HITBOX_SIZES);

            for (int n = 0; n < HITBOX_SIZES; n++) {
                JsonArray chars = new JsonArray();
                chars.add(String.valueOf((char) (HITBOX + n)));

                JsonObject glyph = new JsonObject();
                glyph.addProperty("type", "bitmap");
                glyph.addProperty("file", folders.key("hit_" + n).asString() + ".png");
                glyph.addProperty("height", LINE);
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
        Set<Key> taken = new HashSet<>(); // a font referenced twice, or by itself, is only taken once

        try {
            collect(font, providers, widths, taken);

            if (font.equals(DEFAULT)) {
                VANILLA.forEach(vanilla -> collect(vanilla, providers, widths, taken));
                digits = readDigits(providers);
            }
        } catch (RuntimeException e) {
            warn.accept("Font '" + font.asString() + "' in the pack's assets is malformed: " + e.getMessage());
            return;
        }

        if (providers.isEmpty()) {
            return;
        }

        for (int shift = 0; shift < LINE; shift++) {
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
                         Set<Key> taken) {
        if (!taken.add(font)) {
            return;
        }

        JsonObject json = folders.read("font", font);

        if (json == null) {
            warn.accept("The pack's assets have no readable font '" + font.asString() + "'");
            return;
        }

        for (JsonElement element : json.getAsJsonArray("providers")) {
            JsonObject provider = element.getAsJsonObject().deepCopy();
            provider.remove("filter"); // a canvas draws the same whatever the client's font settings

            switch (provider.get("type").getAsString().replace("minecraft:", "")) {
                case "reference" -> collect(Key.key(provider.get("id").getAsString()), providers, widths, taken);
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

    private boolean measure(JsonObject provider, Map<Integer, Integer> widths) {
        Sheet sheet = sheet(provider);

        if (sheet == null) {
            return false;
        }

        float scale = height(provider) / (float) sheet.height();
        sheet.forEach((symbol, cell) -> widths.putIfAbsent(symbol, glyphAdvance(cell, scale)));

        return true;
    }

    // from the first bitmap provider that holds all ten
    private @Nullable Digits readDigits(List<JsonObject> providers) {
        for (JsonObject provider : providers) {
            Sheet sheet = provider.has("chars") ? sheet(provider) : null;

            if (sheet == null) {
                continue;
            }

            Map<Integer, BufferedImage> found = new HashMap<>();

            sheet.forEach((symbol, cell) -> {
                if (symbol >= '0' && symbol <= '9') {
                    found.putIfAbsent(symbol, cell);
                }
            });

            if (found.size() == 10) {
                int height = height(provider);
                float scale = height / (float) sheet.height();
                List<BufferedImage> cells = IntStream.rangeClosed('0', '9').mapToObj(found::get).toList();
                int advance = cells.stream().mapToInt(cell -> glyphAdvance(cell, scale)).max().orElseThrow();

                return new Digits(cells, height, provider.get("ascent").getAsInt(), advance);
            }
        }

        return null;
    }

    private @Nullable Sheet sheet(JsonObject provider) {
        Key file = Key.key(provider.get("file").getAsString());
        BufferedImage image = image(file);

        if (image == null) {
            warn.accept("The pack's assets have no font texture '" + file.asString() + "'");
            return null;
        }

        List<int[]> rows = provider.getAsJsonArray("chars").asList().stream()
                .map(row -> row.getAsString().codePoints().toArray())
                .toList();

        return new Sheet(image, rows, image.getWidth() / rows.getFirst().length, image.getHeight() / rows.size());
    }

    private static int height(JsonObject provider) {
        return provider.has("height") ? provider.get("height").getAsInt() : BITMAP_HEIGHT;
    }

    // as the client measures a glyph: up to its rightmost pixel that isn't fully transparent, plus one
    private static int glyphAdvance(BufferedImage cell, float scale) {
        for (int x = cell.getWidth() - 1; x >= 0; x--) {
            for (int y = 0; y < cell.getHeight(); y++) {
                if (cell.getRGB(x, y) >>> 24 != 0) {
                    return (int) (0.5 + (x + 1) * scale) + 1;
                }
            }
        }

        return 1;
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
        folders.write("font", key, font.toString());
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