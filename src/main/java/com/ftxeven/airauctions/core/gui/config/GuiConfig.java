package com.ftxeven.airauctions.core.gui.config;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 'dialog' is only set for a layer shown as a dialog
public record GuiConfig(String id,
                        GuiSettings settings,
                        Map<String, ItemConfig> items,
                        @Nullable ConfigurationSection layout,
                        @Nullable DialogConfig dialog,
                        Map<String, ContextOverride> contexts,
                        Map<Integer, PageOverride> pages
) {
    public GuiConfig {
        items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        contexts = Map.copyOf(contexts);
        pages = Map.copyOf(pages);
    }

    public record ContextOverride(GuiSettings settings,
                                  Map<String, ItemConfig> items,
                                  @Nullable ConfigurationSection layout,
                                  @Nullable DialogConfig dialog,
                                  Map<Integer, PageOverride> pages
    ) {
        public ContextOverride {
            items = Map.copyOf(items);
            pages = Map.copyOf(pages);
        }
    }

    // pages only exist for inventories
    public record PageOverride(GuiSettings settings,
                               Map<String, ItemConfig> items,
                               @Nullable ConfigurationSection layout
    ) {
        public PageOverride {
            items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        }
    }

    public GuiConfig forPage(int page) {
        PageOverride override = pages.get(page);
        return override == null
                ? this
                : new GuiConfig(id, override.settings(), override.items(),
                override.layout(), dialog, Map.of(), Map.of());
    }

    public GuiConfig effective(List<String> ancestorChain) {
        ContextOverride best = null;
        int bestLength = -1;

        for (Map.Entry<String, ContextOverride> entry : contexts.entrySet()) {
            String[] path = parseContextPath(entry.getKey());

            if (path.length > bestLength && matchesTail(ancestorChain, path)) {
                best = entry.getValue();
                bestLength = path.length;
            }
        }

        return best == null
                ? this
                : new GuiConfig(id, best.settings(), best.items(),
                best.layout(), best.dialog(), Map.of(), best.pages());
    }

    private static String[] parseContextPath(String key) {
        return key.split("\\|");
    }

    private static boolean matchesTail(List<String> chain,
                                       String[] path) {
        if (path.length > chain.size()) {
            return false;
        }

        int offset = chain.size() - path.length;

        for (int i = 0; i < path.length; i++) {
            if (!chain.get(offset + i).equals(path[i])) {
                return false;
            }
        }

        return true;
    }
}