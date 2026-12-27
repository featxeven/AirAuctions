package com.ftxeven.airauctions.core.gui.dialog.canvas;

import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.GuiConfig;
import com.ftxeven.airauctions.core.gui.config.SharedConfig;
import com.ftxeven.airauctions.core.gui.render.MaterialResolver;
import net.kyori.adventure.key.Key;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static com.ftxeven.airauctions.core.gui.config.DialogMetrics.*;

// The resource pack's side of canvases: their fonts, and their real items. The client only draws an item in a slot,
// and a dialog only has slots below the canvas, so each item gets a body there and is drawn up to its layer by a copy
// of its item definition. There is one copy per model, holding every position it can take, and the stack names one.
// Stack counts are one more body after the items, as only a later body draws over an earlier one
public final class CanvasPack {

    // the string of an item's custom model data that names its position, past the ones items use for their looks
    public static final int POSITION_STRING = 16;
    // the places of a stack count, the units being place 0
    public static final int COUNT_PLACES = 2;

    // positions past which the pack gets slow for clients to load
    private static final int LARGE_PACK = 5_000;

    public record Size(int width,
                       int height) {
    }

    public record Corner(int x,
                         int y) {
    }

    // where an item is drawn: 'size' pixels wide, with its corner 'dx' and 'dy' pixels from that of its slot
    public record Position(int dx,
                           int dy,
                           int size) {

        // for the item at 'x', 'y' of a canvas, drawn by the 'body'th body under it, whose slot is centered below
        public static Position of(int x,
                                  int y,
                                  int size,
                                  Size canvas,
                                  int body) {
            int slotTop = Math.ceilDiv(canvas.height(), LINE) * LINE
                    + TEXT_PADDING + BODY_SPACING + body * (SLOT + BODY_SPACING);

            return new Position(x - canvas.width() / 2 + SLOT / 2, y - slotTop, size);
        }

        public String name() {
            return dx + "_" + dy + "_" + size;
        }
    }

    // one writing of the pack, as showing a canvas asks about it. 'positions' are the names of those the copy of each
    // model holds. 'counts' are, by canvas size, the bodies a count can be drawn from, each numbering its corners
    public record Written(PackFolders folders,
                          PackFonts fonts,
                          Map<Key, Set<String>> positions,
                          Map<Size, NavigableMap<Integer, Map<Corner, Integer>>> counts) {
    }

    // a dialog to write for, under the name warnings give it
    private record Screen(String owner,
                          DialogConfig dialog) {
        private boolean hasCanvas() {
            return dialog.body().values().stream().anyMatch(body -> body.type() == DialogConfig.BodyType.CANVAS);
        }
    }

    private final Path guisFolder;
    private final Logger logger;
    private final MaterialResolver materials;
    private final Consumer<String> warn;

    private volatile @Nullable Written written;

    public CanvasPack(JavaPlugin plugin,
                      MaterialResolver materials,
                      Consumer<String> warn) {
        this.guisFolder = plugin.getDataFolder().toPath().resolve("guis");
        this.logger = plugin.getLogger();
        this.materials = materials;
        this.warn = warn;
    }

    // null when there is no pack. A showing holds on to one writing, so that a reload can't change it halfway
    public @Nullable Written written() {
        return written;
    }

    // 'prompts' are the dialogs of the prompts, by name: they can hold a canvas as much as a GUI can
    public void write(SharedConfig.Pack pack,
                      Collection<GuiConfig> guis,
                      Map<String, DialogConfig> prompts) {
        PackFolders folders = new PackFolders(guisFolder.resolve(pack.assets()), guisFolder.resolve(pack.output()),
                pack.namespace(), pack.path());
        List<Screen> canvases = screens(guis, prompts).filter(Screen::hasCanvas).toList();

        try {
            // published once it is whole, so that a dialog shown meanwhile never sees half of it
            written = build(folders, canvases);
        } catch (IOException | RuntimeException e) {
            written = null;
            warn.accept("Could not write the canvas pack: " + e.getMessage());
        }
    }

    // null when nothing has a canvas
    private @Nullable Written build(PackFolders folders, List<Screen> canvases) throws IOException {
        folders.clear();
        // there with or without a canvas, as it's where the owner puts what canvases are made of
        Files.createDirectories(folders.assets());

        if (canvases.isEmpty()) {
            return null;
        }

        CanvasSurvey survey = new CanvasSurvey(materials, folders.sources("items"), warn);
        canvases.forEach(screen -> survey.add(screen.owner(), screen.dialog()));

        PackFonts fonts = PackFonts.write(folders, warn);
        Map<Key, Set<String>> positions = Map.of();
        Map<Size, NavigableMap<Integer, Map<Corner, Integer>>> counts = Map.of();

        if (!survey.items().isEmpty()) {
            ItemMover mover = new ItemMover(folders, warn);
            mover.writeShared();
            positions = mover.write(survey.items());
            counts = StackCounts.write(folders, fonts.digits(), survey.stacks(), warn);
        }

        report(folders, fonts, positions);

        return new Written(folders, fonts, positions, counts);
    }

    private void report(PackFolders folders,
                        PackFonts fonts,
                        Map<Key, Set<String>> positions) {
        int total = positions.values().stream().mapToInt(Set::size).sum();

        if (!fonts.has(PackFonts.DEFAULT)) {
            warn.accept("Canvas text needs the client's default font: copy assets/minecraft/font and "
                    + "assets/minecraft/textures/font from its jar into " + folders.assets());
        }

        if (total > LARGE_PACK) {
            warn.accept("The canvas pack draws items at " + total + " model positions, which clients are slow to "
                    + "load: layers with 'source-item' or a placeholder material can draw every item definition in "
                    + folders.assets() + ", so list what they can show under their 'models' where you know it");
        }

        logger.info("Wrote the canvas pack (" + positions.size() + " item copies) to " + folders.output()
                + ", add its 'assets' to your resource pack");
    }

    // every dialog once
    private static Stream<Screen> screens(Collection<GuiConfig> guis,
                                          Map<String, DialogConfig> prompts) {
        return Stream.concat(
                guis.stream().flatMap(gui -> variants(gui)
                        .map(GuiConfig::dialog)
                        .filter(Objects::nonNull)
                        .map(dialog -> new Screen("GUI '" + gui.id() + "'", dialog))),
                prompts.entrySet().stream()
                        .map(prompt -> new Screen("prompt '" + prompt.getKey() + "'", prompt.getValue()))
        ).distinct();
    }

    // a GUI with all its contexts and pages
    private static Stream<GuiConfig> variants(GuiConfig gui) {
        return Stream.concat(Stream.of(gui), Stream.concat(
                        gui.contexts().values().stream(), gui.pages().values().stream())
                .flatMap(CanvasPack::variants));
    }
}