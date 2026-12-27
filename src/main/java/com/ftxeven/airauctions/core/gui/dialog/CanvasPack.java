package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.GuiConfig;
import com.ftxeven.airauctions.core.gui.config.Props;
import com.ftxeven.airauctions.core.gui.config.Schemas.BodyFields;
import com.ftxeven.airauctions.core.gui.config.Schemas.ItemFields;
import com.ftxeven.airauctions.core.gui.config.Schemas.LayerFields;
import com.ftxeven.airauctions.core.gui.config.SharedConfig;
import com.ftxeven.airauctions.core.gui.render.MaterialResolver;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.key.Key;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.stream.Stream;

// The resource pack's side of canvases: their fonts, and their real items. The client only draws an item in a slot,
// and a dialog only has slots below the canvas, so each item gets a body there and a copy of its item definition that
// draws it up where its layer is
public final class CanvasPack {

    // the client's dialog layout, in pixels
    static final int SLOT = 16;
    private static final int TEXT_PADDING = 4; // around a body's text
    private static final int BODY_SPACING = 10;

    // item copies past which the pack gets slow for clients to load
    private static final int LARGE_PACK = 5_000;

    // invisible, and three slots wide: keeps an item's bounds larger than a slot, so that the client draws past it
    private static final String ANCHOR = """
            {"textures": {"empty": "%1$s", "particle": "%1$s"}, "elements": [
              {"from": [-16, -16, 8], "to": [-15.9, -15.9, 8.1], "faces": {"north": {"uv": [0, 0, 1, 1], "texture": "#empty"}}},
              {"from": [31.9, 31.9, 8], "to": [32, 32, 8.1], "faces": {"north": {"uv": [0, 0, 1, 1], "texture": "#empty"}}}]}
            """;

    private static final String EMPTY_ITEM = """
            {"model": {"type": "minecraft:empty"}}
            """;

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

    private record Written(Folders folders,
                           Set<Key> items,
                           PackFonts fonts) {
    }

    // a dialog to write for, under the name warnings give it
    private record Screen(String owner,
                          DialogConfig dialog) {
        private boolean hasCanvas() {
            return dialog.body().values().stream().anyMatch(body -> body.type() == DialogConfig.BodyType.CANVAS);
        }
    }

    private record Corner(int x,
                          int y) {
    }

    // an item of one model, drawn 'size' pixels wide with its corner 'dx' and 'dy' pixels from that of its slot
    record Placement(Key model,
                     int dx,
                     int dy,
                     int size) {

        // for the item at 'x', 'y' of a canvas, drawn by the 'body'th body under it, whose slot is centered below
        static Placement of(Key model,
                            int x,
                            int y,
                            int size,
                            int canvasWidth,
                            int canvasHeight,
                            int body) {
            int slotTop = Math.ceilDiv(canvasHeight, CanvasRenderer.LINE) * CanvasRenderer.LINE
                    + TEXT_PADDING + BODY_SPACING + body * (SLOT + BODY_SPACING);

            return new Placement(model, x - canvasWidth / 2 + SLOT / 2, y - slotTop, size);
        }

        private String name() {
            return model.namespace() + "/" + model.value() + "/" + dx + "_" + dy + "_" + size;
        }
    }

    // where one writing reads from and writes to, and what it calls what it writes
    record Folders(Path assets,
                   Path output,
                   String namespace,
                   String path) {

        Key key(String name) {
            return Key.key(namespace, path + "/" + name);
        }

        Path source(String kind, Key key, String extension) {
            return assets.resolve(key.namespace()).resolve(kind).resolve(key.value() + extension);
        }

        // every definition of 'kind' in the assets. What was generated is never a source
        Set<Key> sources(String kind) throws IOException {
            Set<Key> found = new LinkedHashSet<>();

            try (Stream<Path> files = Files.walk(assets)) {
                for (Path file : files.filter(file -> file.toString().endsWith(".json")).sorted().toList()) {
                    Path relative = assets.relativize(file);

                    if (relative.getNameCount() < 3 || !relative.getName(1).toString().equals(kind)) {
                        continue;
                    }

                    String owner = relative.getName(0).toString();
                    String name = relative.subpath(2, relative.getNameCount()).toString()
                            .replace(File.separatorChar, '/');
                    String value = name.substring(0, name.length() - ".json".length());

                    if (Key.parseable(owner + ":" + value)
                            && !(owner.equals(namespace) && value.startsWith(path + "/"))) {
                        found.add(Key.key(owner, value));
                    }
                }
            }

            return found;
        }

        @Nullable JsonObject json(String kind, Key key) {
            try {
                return JsonParser.parseString(Files.readString(source(kind, key, ".json"))).getAsJsonObject();
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        void save(String kind, Key key, String extension, byte[] content) throws IOException {
            Path file = output.resolve("assets").resolve(key.namespace()).resolve(kind)
                    .resolve(key.value() + extension);

            Files.createDirectories(file.getParent());
            Files.write(file, content);
        }

        // a texture of one color
        void texture(Key key, int width, int height, int argb) throws IOException {
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    image.setRGB(x, y, argb);
                }
            }

            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "png", bytes);
            save("textures", key, ".png", bytes.toByteArray());
        }

        // only the folders a writing owns, as 'output' can be a pack with files of its own
        private void clear() throws IOException {
            for (String kind : List.of("items", "models", "font", "textures", "textures/item")) {
                Path folder = output.resolve("assets").resolve(namespace).resolve(kind).resolve(path);

                if (!Files.exists(folder)) {
                    continue;
                }

                try (Stream<Path> walk = Files.walk(folder)) {
                    for (Path file : walk.sorted(Comparator.reverseOrder()).toList()) {
                        Files.delete(file);
                    }
                }
            }
        }
    }

    // Showing

    // null when there is no pack
    @Nullable PackFonts fonts() {
        Written current = written;

        return current != null ? current.fonts() : null;
    }

    // the body that draws 'stack' at the layer's place on the canvas. Null when the pack has no copy for it
    @Nullable DialogBody place(ItemStack stack,
                               ResolvedDialog.Body.Canvas canvas,
                               ResolvedDialog.Layer layer,
                               int body,
                               String context) {
        Written current = written;
        Key model = stack.getData(DataComponentTypes.ITEM_MODEL);

        if (current == null || model == null) {
            return null;
        }

        Key copy = current.folders().key(
                Placement.of(model, layer.x(), layer.y(), layer.width(), canvas.width(), canvas.height(), body).name());

        if (!current.items().contains(copy)) {
            warn.accept(context + " has no copy of '" + model.asString() + "' in the pack, "
                    + "is its item definition in the pack's assets?");
            return null;
        }

        ItemStack moved = stack.clone();
        moved.setData(DataComponentTypes.ITEM_MODEL, copy);

        return slot(moved);
    }

    // holds the body of an item that isn't showing, as the copies of the ones after it are drawn from further down
    DialogBody gap() {
        Written current = written;
        ItemStack stack = new ItemStack(Material.PAPER);

        // a reload can take the pack away while a dialog is being built, which is closed right after
        if (current != null) {
            stack.setData(DataComponentTypes.ITEM_MODEL, current.folders().key("empty"));
        }

        return slot(stack);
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

    // Writing

    // 'prompts' are the dialogs of the prompts, by name: they can hold a canvas as much as a GUI can
    public void write(SharedConfig.Pack pack,
                      Collection<GuiConfig> guis,
                      Map<String, DialogConfig> prompts) {
        Folders folders = new Folders(guisFolder.resolve(pack.assets()), guisFolder.resolve(pack.output()),
                pack.namespace(), pack.path());
        List<Screen> canvases = screens(guis, prompts).filter(Screen::hasCanvas).toList();

        try {
            // published once it is whole, so that a dialog shown meanwhile never sees half of it
            written = build(folders, canvases);
        } catch (IOException | UncheckedIOException e) {
            written = null;
            warn.accept("Could not write the canvas pack: " + e.getMessage());
        }
    }

    // null when nothing has a canvas
    private @Nullable Written build(Folders folders, List<Screen> canvases) throws IOException {
        folders.clear();

        if (canvases.isEmpty()) {
            return null;
        }

        Files.createDirectories(folders.assets());

        Set<Key> sources = folders.sources("items");
        Set<Placement> wanted = new LinkedHashSet<>();
        canvases.forEach(screen -> request(screen, sources, wanted));

        PackFonts fonts = PackFonts.write(folders, warn);
        Set<Key> items = writeItems(folders, wanted);

        if (!fonts.has(PackFonts.DEFAULT)) {
            warn.accept("Canvas text needs the client's default font: copy assets/minecraft/font and "
                    + "assets/minecraft/textures/font from its jar into " + folders.assets());
        }

        if (items.size() > LARGE_PACK) {
            warn.accept("The canvas pack has " + items.size() + " item copies, which clients are slow to load: "
                    + "'source-item' and placeholder materials copy every item definition in " + folders.assets()
                    + " for each position, so keep only the ones they can show");
        }

        logger.info("Wrote the canvas pack (" + items.size() + " item copies) to " + folders.output()
                + ", add its 'assets' to your resource pack");

        return new Written(folders, items, fonts);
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

    private void request(Screen screen,
                         Set<Key> sources,
                         Set<Placement> wanted) {
        screen.dialog().body().forEach((name, body) -> {
            if (DialogConfig.Layer.items(body.layers()) == 0) {
                return;
            }

            for (Props shape : body.tiered().variants()) {
                walk(body.layers(), DialogConfig.numbers(shape.get(BodyFields.SIZE)), Set.of(new Corner(0, 0)), 0,
                        Map.of(), screen.owner() + ", canvas '" + name + "'", sources, wanted);
            }
        });
    }

    // adds a placement for every item 'layers' can show, from each of the corners they can be placed from. 'body' is
    // the body under the canvas that the first of them takes, 'outer' the counters of the repeats around them
    private void walk(Map<String, DialogConfig.Layer> layers,
                      List<Integer> canvas,
                      Set<Corner> parents,
                      int body,
                      Map<String, String> outer,
                      String owner,
                      Set<Key> sources,
                      Set<Placement> wanted) {
        for (Map.Entry<String, DialogConfig.Layer> entry : layers.entrySet()) {
            DialogConfig.Layer layer = entry.getValue();
            int each = layer.itemsPerCopy();

            if (each == 0) {
                continue;
            }

            String context = owner + ", layer '" + entry.getKey() + "'";
            List<Props> shapes = layer.tiered().variants();

            for (int copy = 0; copy < layer.copies(); copy++, body += each) {
                for (Props shape : shapes) {
                    DialogConfig.Grid grid = DialogConfig.Grid.of(DialogConfig.numbers(shape.get(BodyFields.REPEAT)));

                    if (copy >= (grid != null ? grid.size() : 1)) {
                        continue;
                    }

                    Map<String, String> vars = new HashMap<>(outer);
                    int column = 0;
                    int row = 0;

                    if (grid != null) {
                        grid.count(vars, copy);
                        column = copy % grid.columns();
                        row = copy / grid.columns();
                    }

                    DialogResolver.Cell cell = DialogResolver.Cell.of(shape, values -> values == null
                            ? List.of()
                            : DialogConfig.numbers(values.stream().map(value -> DialogConfig.fill(value, vars)).toList()));
                    Set<Corner> corners = new LinkedHashSet<>();

                    for (Corner parent : parents) {
                        corners.add(new Corner(parent.x() + cell.left(column), parent.y() + cell.top(row)));
                    }

                    if (LayerFields.drawsItem(shape)) {
                        for (Key model : models(shape, sources, context)) {
                            for (Corner corner : corners) {
                                wanted.add(Placement.of(model, corner.x(), corner.y(), cell.width(),
                                        canvas.get(0), canvas.get(1), body));
                            }
                        }
                    }

                    walk(layer.layers(), canvas, corners, body + (layer.drawsItem() ? 1 : 0),
                            vars, context, sources, wanted);
                }
            }
        }
    }

    // what the item of a layer can be drawn with: the model it names, or else any in the assets
    private Set<Key> models(Props shape,
                            Set<Key> sources,
                            String context) {
        if (!LayerFields.namesModel(shape)) {
            if (sources.isEmpty()) {
                warn.accept(context + " can show any item, but the pack's assets have no item definitions");
            }

            return sources;
        }

        String itemModel = shape.get(ItemFields.ITEM_MODEL);
        Key model = itemModel != null
                ? materials.resolveItemModel(itemModel, context)
                : materials.model(shape.get(ItemFields.MATERIAL), context);

        return model != null ? Set.of(model) : Set.of();
    }

    private Set<Key> writeItems(Folders folders, Set<Placement> wanted) throws IOException {
        if (wanted.isEmpty()) {
            return Set.of();
        }

        ItemMover mover = new ItemMover(folders, warn);
        Set<Key> done = new HashSet<>();

        for (Placement placement : wanted) {
            JsonObject definition = mover.definition(placement);

            if (definition != null) {
                Key key = folders.key(placement.name());
                folders.save("items", key, ".json", definition.toString().getBytes(StandardCharsets.UTF_8));
                done.add(key);
            }
        }

        // model textures are only stitched from under 'item/'
        Key texture = Key.key(folders.namespace(), "item/" + folders.path() + "/empty");

        folders.texture(texture, SLOT, SLOT, 0);
        folders.save("models", folders.key("anchor"), ".json",
                ANCHOR.formatted(texture.asString()).getBytes(StandardCharsets.UTF_8));
        folders.save("items", folders.key("empty"), ".json", EMPTY_ITEM.getBytes(StandardCharsets.UTF_8));

        return Set.copyOf(done);
    }
}