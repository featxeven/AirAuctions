package com.ftxeven.airauctions.core.gui.dialog;

import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.config.GuiConfig;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.inventory.RenderEntry;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

// What a dialog is settled from: the configured dialog, what it is shown with, and the context of whoever shows it.
// 'entries' answers what a named list holds, null when there is no screen to ask
public record DialogSource(String guiId,
                           DialogConfig config,
                           GuiSettings.Dialog settings,
                           Map<String, String> placeholders,
                           long openTick,
                           Function<String, String> flagResolver,
                           Function<String, @Nullable List<RenderEntry>> entries
) {

    // null when the session's GUI has no dialog
    public static @Nullable DialogSource of(GuiSession session,
                                            Function<String, @Nullable List<RenderEntry>> entries) {
        GuiConfig definition = session.definition();
        DialogConfig config = definition.dialog();

        if (config == null) {
            return null;
        }

        Map<String, String> placeholders = new LinkedHashMap<>(session.placeholders());

        config.state().keySet().forEach(key -> placeholders.put("state_" + key,
                config.state(key, session.attribute(DialogConfig.stateAttribute(key), String.class))));

        return new DialogSource(
                definition.id(),
                config,
                definition.settings().dialog(),
                placeholders,
                session.openTick(),
                session.flagResolver(),
                entries
        );
    }
}