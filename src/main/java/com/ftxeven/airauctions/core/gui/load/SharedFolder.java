package com.ftxeven.airauctions.core.gui.load;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.logging.Logger;
import java.util.stream.Stream;

// a folder of guis/ whose files are all read together, whatever their names and depth
final class SharedFolder {

    private SharedFolder() {
    }

    // hands 'reader' every .yml under 'folder' with its path from guis/. False when one couldn't be read
    static boolean read(Path guisFolder,
                        String folder,
                        Logger logger,
                        BiConsumer<YamlConfiguration, String> reader) {
        Path root = guisFolder.resolve(folder);

        if (!Files.isDirectory(root)) {
            return true;
        }

        List<Path> files;

        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(path -> path.toString().endsWith(".yml")).sorted().toList();
        } catch (IOException e) {
            logger.severe("Could not walk guis/" + folder + " folder: " + e.getMessage());
            return false;
        }

        boolean ok = true;

        for (Path file : files) {
            String label = guisFolder.relativize(file).toString().replace(File.separatorChar, '/');
            YamlConfiguration yaml = new YamlConfiguration();

            try {
                yaml.load(file.toFile());
                reader.accept(yaml, label);
            } catch (IOException | InvalidConfigurationException e) {
                logger.severe("Could not read '" + label + "': " + e.getMessage());
                ok = false;
            }
        }

        return ok;
    }
}