package com.ftxeven.airauctions.core.gui.dialog.canvas;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

// where one writing of the pack reads from and writes to, and what it calls what it writes
public record PackFolders(Path assets,
                          Path output,
                          String namespace,
                          String path) {

    // every kind of folder a writing puts files in
    private static final List<String> OWNED = List.of("items", "models", "font", "textures", "textures/item");

    Key key(String name) {
        return Key.key(namespace, path + "/" + name);
    }

    // model textures are only stitched from under 'item/'
    Key itemTexture(String name) {
        return Key.key(namespace, "item/" + path + "/" + name);
    }

    // the definition that draws the items of 'model' on a canvas
    Key copy(Key model) {
        return key(model.namespace() + "/" + model.value());
    }

    // the definition that draws the counts of a canvas of this size from the 'body'th body under it
    Key count(CanvasPack.Size size, int body) {
        return key("count/" + size.width() + "x" + size.height() + "_" + body);
    }

    Path source(String kind, Key key, String extension) {
        return file(assets, kind, key, extension);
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
                String name = relative.subpath(2, relative.getNameCount()).toString().replace(File.separatorChar, '/');
                String value = name.substring(0, name.length() - ".json".length());

                if (Key.parseable(owner + ":" + value)
                        && !(owner.equals(namespace) && value.startsWith(path + "/"))) {
                    found.add(Key.key(owner, value));
                }
            }
        }

        return found;
    }

    // null when the file isn't there or isn't a JSON object
    @Nullable JsonObject read(String kind, Key key) {
        try {
            return JsonParser.parseString(Files.readString(source(kind, key, ".json"))).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    void write(String kind, Key key, String json) throws IOException {
        write(kind, key, ".json", json.getBytes(StandardCharsets.UTF_8));
    }

    void image(Key key, BufferedImage image) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        write("textures", key, ".png", bytes.toByteArray());
    }

    // a texture of one color
    void solid(Key key, int width, int height, int argb) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = new int[width * height];

        Arrays.fill(pixels, argb);
        image.setRGB(0, 0, width, height, pixels, 0, width);
        image(key, image);
    }

    // only the folders a writing owns, as 'output' can be a pack with files of its own
    void clear() throws IOException {
        for (String kind : OWNED) {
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

    private void write(String kind, Key key, String extension, byte[] content) throws IOException {
        Path file = file(output.resolve("assets"), kind, key, extension);

        Files.createDirectories(file.getParent());
        Files.write(file, content);
    }

    private static Path file(Path assets, String kind, Key key, String extension) {
        return assets.resolve(key.namespace()).resolve(kind).resolve(key.value() + extension);
    }
}