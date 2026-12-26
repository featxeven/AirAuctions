package com.ftxeven.airauctions.core.gui.config;

import com.ftxeven.airauctions.core.message.Placeholders;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.text.Normalizer;
import java.util.Collections;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

// what guis/.fonts/ says about the resource pack: how wide each font's characters are, which copies draw lower, which
// characters move the cursor and which one answers the mouse. The server never sees the pack, so a canvas is only as
// exact as this is
public record Fonts(@Nullable Spacing spacing,
                    @Nullable Hitbox hitbox,
                    Map<Key, Font> declared) {

    public static final Key DEFAULT = Key.key("minecraft", "default");
    public static final int DEFAULT_ADVANCE = 6;
    public static final Fonts NONE = new Fonts(null, null, Map.of());

    public Fonts {
        declared = Map.copyOf(declared);
    }

    public @Nullable Font get(Key key) {
        return declared.get(key);
    }

    // 'advances' is how far each listed character moves the cursor, every other one moves it 'fallback'.
    // 'shifted' names the copies drawing 1-8 pixels lower, null when the pack has none
    public record Font(Key key,
                       @Nullable String shifted,
                       int fallback,
                       Map<Integer, Integer> advances) {

        public Font {
            advances = Map.copyOf(advances);
        }

        public int advance(int symbol) {
            if (symbol == Placeholders.BREAK) {
                return 0;
            }

            Integer advance = advances.get(symbol);

            if (advance == null) {
                // an accented letter is about as wide as its plain one
                advance = advances.get(
                        Normalizer.normalize(Character.toString(symbol), Normalizer.Form.NFD).codePointAt(0));
            }

            return advance != null ? advance : fallback;
        }

        // the font that draws this one 'shift' pixels below the top of a line, null when there is none
        public @Nullable Key lowered(int shift) {
            if (shift == 0) {
                return key;
            }

            if (shifted == null) {
                return null;
            }

            String name = shifted.replace("{shift}", String.valueOf(shift));
            return Key.parseable(name) ? Key.key(name) : null;
        }
    }

    // characters of one font by how far they move the cursor. Holds -1 and 1, so any distance can be made
    public record Spacing(Key font,
                          NavigableMap<Integer, String> characters) {

        public Spacing {
            characters = Collections.unmodifiableNavigableMap(new TreeMap<>(characters));
        }

        public Component move(int pixels) {
            if (pixels == 0) {
                return Component.empty();
            }

            // longest steps first
            NavigableMap<Integer, String> steps = pixels < 0
                    ? characters.headMap(0, false)
                    : characters.tailMap(0, false).descendingMap();

            StringBuilder moves = new StringBuilder();
            int left = pixels;

            for (Map.Entry<Integer, String> step : steps.entrySet()) {
                while (Math.abs(left) >= Math.abs(step.getKey())) {
                    moves.append(step.getValue());
                    left -= step.getKey();
                }
            }

            return Component.text(moves.toString()).font(font);
        }
    }

    // an invisible glyph 9 pixels tall. What answers the mouse on a canvas is drawn with it, as the client only hits
    // a glyph where it is drawn
    public record Hitbox(Key font,
                         String glyph) {
    }
}