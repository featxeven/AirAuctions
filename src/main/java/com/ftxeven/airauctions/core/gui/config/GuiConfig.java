package com.ftxeven.airauctions.core.gui.config;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 'dialog' is only set when shown as a dialog. A context or a page is a GuiConfig of its own, already merged onto
// what is beneath it: 'contexts' by the path of GUIs that led here, 'pages' by number
public record GuiConfig(String id,
                        GuiSettings settings,
                        Map<String, ItemConfig> items,
                        @Nullable ConfigurationSection layout,
                        @Nullable DialogConfig dialog,
                        Map<String, GuiConfig> contexts,
                        Map<Integer, GuiConfig> pages
) {
    public GuiConfig {
        items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        contexts = Map.copyOf(contexts);
        pages = Map.copyOf(pages);
    }

    public GuiConfig forPage(int page) {
        return pages.getOrDefault(page, this);
    }

    // the context with the longest path that 'ancestorChain' ends with
    public GuiConfig effective(List<String> ancestorChain) {
        GuiConfig best = this;
        int bestLength = -1;

        for (Map.Entry<String, GuiConfig> entry : contexts.entrySet()) {
            List<String> path = List.of(entry.getKey().split("\\|"));
            int offset = ancestorChain.size() - path.size();

            if (offset >= 0 && path.size() > bestLength
                    && ancestorChain.subList(offset, ancestorChain.size()).equals(path)) {
                best = entry.getValue();
                bestLength = path.size();
            }
        }

        return best;
    }
}