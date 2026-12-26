package com.ftxeven.airauctions.core.config;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

// writes the .yml files the jar bundles under one folder into the plugin's data folder
public final class ResourceExtractor {

    private final JavaPlugin plugin;

    public ResourceExtractor(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    // Only missing files are written. 'root' ends with '/', 'seeded' are folder names directly inside it,
    // which are only filled while they don't exist
    public void extract(String root, Set<String> seeded) {
        Path data = plugin.getDataFolder().toPath();

        // settled before anything is written: the first file written creates its folder.
        List<String> skipped = seeded.stream()
                .map(folder -> root + folder + "/")
                .filter(folder -> Files.isDirectory(data.resolve(folder)))
                .toList();

        try (JarFile jar = new JarFile(jarFile())) {
            jar.stream()
                    .map(JarEntry::getName)
                    .filter(name -> name.startsWith(root) && name.endsWith(".yml"))
                    .filter(name -> skipped.stream().noneMatch(name::startsWith))
                    .filter(name -> Files.notExists(data.resolve(name)))
                    .forEach(name -> plugin.saveResource(name, false));
        } catch (IOException | URISyntaxException e) {
            plugin.getLogger().warning("Could not extract the bundled '" + root + "' files: " + e.getMessage());
        }
    }

    private File jarFile() throws URISyntaxException {
        return new File(plugin.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
    }
}