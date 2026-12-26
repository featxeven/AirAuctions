package com.ftxeven.airauctions.core.gui.inventory;

import com.ftxeven.airauctions.core.gui.config.Tiered;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Function;

// one thing a screen draws. 'entryId' is null for an entry with no stable identity across re-renders
public record RenderEntry(Tiered template,
                          @Nullable ItemStack baseItem,
                          Map<String, String> placeholders,
                          Function<String, String> flags,
                          @Nullable String entryId,
                          @Nullable String kind
) {

    // whether the entry with the id 'before' is gone. One without a stable identity never counts as such
    public static boolean replaced(@Nullable String before,
                                   @Nullable String after) {
        return before != null && !before.equals(after);
    }
}