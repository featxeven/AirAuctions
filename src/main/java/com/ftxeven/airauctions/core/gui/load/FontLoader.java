package com.ftxeven.airauctions.core.gui.load;

import com.ftxeven.airauctions.core.gui.config.Fonts;
import net.kyori.adventure.key.Key;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

public final class FontLoader {

    private static final String FOLDER = ".fonts";
    private static final Set<String> ROOT_KEYS = Set.of("spacing", "hitbox", "fonts");
    private static final Set<String> SPACING_KEYS = Set.of("font", "advances");
    private static final Set<String> HITBOX_KEYS = Set.of("font", "glyph");
    private static final Set<String> FONT_KEYS = Set.of("shifted", "default-advance", "advances");

    private final Logger logger;
    private final Sections sections;
    private final Path guisFolder;

    private final Map<Key, Fonts.Font> fonts = new HashMap<>();
    private Fonts.@Nullable Spacing spacing;
    private Fonts.@Nullable Hitbox hitbox;
    private boolean ok = true;

    public FontLoader(Logger logger,
                      Path guisFolder) {
        this.logger = logger;
        this.sections = new Sections(logger::warning);
        this.guisFolder = guisFolder;
    }

    public boolean load() {
        boolean read = SharedFolder.read(guisFolder, FOLDER, logger, this::collect);

        // once every file is in, as its font may be declared in another one
        if (hitbox != null) {
            checkHitbox(hitbox);
        }

        return read && ok;
    }

    public Fonts fonts() {
        return new Fonts(spacing, hitbox, fonts);
    }

    private void collect(YamlConfiguration yaml,
                         String file) {
        sections.warnUnknown(yaml, ROOT_KEYS, file);
        readSpacing(sections.map(yaml, "spacing", file), file);
        readHitbox(sections.map(yaml, "hitbox", file), file);
        readFonts(sections.map(yaml, "fonts", file), file);
    }

    private void readSpacing(@Nullable ConfigurationSection sec,
                             String file) {
        if (sec == null) {
            return;
        }

        String context = file + " spacing";
        sections.warnUnknown(sec, SPACING_KEYS, context);

        Key font = key(sec.getString("font"), context);
        NavigableMap<Integer, String> steps = new TreeMap<>();

        advances(sec, context).forEach((pixels, characters) -> {
            if (!characters.isEmpty()) {
                steps.put(pixels, Character.toString(characters.codePointAt(0)));
            }
        });

        if (font == null) {
            return;
        }

        if (!steps.containsKey(-1) || !steps.containsKey(1)) {
            fail(context + " needs a character for -1 and one for 1");
        } else if (spacing != null) {
            fail(context + ": 'spacing' is already declared in another file");
        } else {
            spacing = new Fonts.Spacing(font, steps);
        }
    }

    private void readHitbox(@Nullable ConfigurationSection sec,
                            String file) {
        if (sec == null) {
            return;
        }

        String context = file + " hitbox";
        sections.warnUnknown(sec, HITBOX_KEYS, context);

        Key font = key(sec.getString("font"), context);
        String glyph = sec.getString("glyph", "");

        if (font == null) {
            return;
        }

        if (glyph.codePointCount(0, glyph.length()) != 1) {
            fail(context + " needs a single character as 'glyph'");
        } else if (hitbox != null) {
            fail(context + ": 'hitbox' is already declared in another file");
        } else {
            hitbox = new Fonts.Hitbox(font, glyph);
        }
    }

    private void checkHitbox(Fonts.Hitbox declared) {
        Fonts.Font font = fonts.get(declared.font());

        if (font == null || font.shifted() == null
                || font.advances().getOrDefault(declared.glyph().codePointAt(0), 0) < 1) {
            fail("The hitbox font '" + declared.font().asString() + "' has to be listed under 'fonts', with 'shifted' "
                    + "and the width of its glyph under 'advances'");
        }
    }

    private void readFonts(@Nullable ConfigurationSection sec,
                           String file) {
        if (sec == null) {
            return;
        }

        for (String name : sec.getKeys(false)) {
            String context = file + " font '" + name + "'";
            Key key = key(name, context);
            ConfigurationSection font = sec.getConfigurationSection(name);

            if (font == null) {
                fail(context + " must be a map, '{}' when there is nothing to say about it");
            } else if (key != null && fonts.putIfAbsent(key, font(key, font, context)) != null) {
                fail(context + " is already declared");
            }
        }
    }

    private Fonts.Font font(Key key,
                            ConfigurationSection sec,
                            String context) {
        sections.warnUnknown(sec, FONT_KEYS, context);

        String shifted = sec.getString("shifted");

        if (shifted != null
                && (!shifted.contains("{shift}") || !Key.parseable(shifted.replace("{shift}", "1")))) {
            fail(context + " has a 'shifted' that isn't a font name holding '{shift}'");
        }

        Map<Integer, Integer> widths = new HashMap<>();

        advances(sec, context).forEach((pixels, characters) ->
                characters.codePoints().forEach(symbol -> widths.put(symbol, pixels)));

        return new Fonts.Font(key, shifted, sec.getInt("default-advance", Fonts.DEFAULT_ADVANCE), widths);
    }

    // 'advances': pixels -> the characters that move the cursor that far
    private Map<Integer, String> advances(ConfigurationSection sec,
                                          String context) {
        Map<Integer, String> advances = new LinkedHashMap<>();
        ConfigurationSection written = sections.map(sec, "advances", context);

        if (written == null) {
            return advances;
        }

        for (String pixels : written.getKeys(false)) {
            try {
                advances.put(Integer.parseInt(pixels.trim()), written.getString(pixels, ""));
            } catch (NumberFormatException e) {
                fail(context + ": 'advances." + pixels + "' isn't a number of pixels");
            }
        }

        return advances;
    }

    private @Nullable Key key(@Nullable String raw,
                              String context) {
        if (raw != null && Key.parseable(raw)) {
            return Key.key(raw);
        }

        fail(context + " needs a resource pack font, such as 'namespace:name'");
        return null;
    }

    private void fail(String message) {
        logger.severe(message);
        ok = false;
    }
}