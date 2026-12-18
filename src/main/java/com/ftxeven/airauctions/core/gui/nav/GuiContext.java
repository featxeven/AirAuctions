package com.ftxeven.airauctions.core.gui.nav;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

public record GuiContext(ScreenKey screen,
                         List<String> originChain,
                         Function<String, String> flagResolver,
                         Map<String, Object> arguments,
                         @Nullable GuiContext previous) {
    public GuiContext {
        arguments = Map.copyOf(arguments);
    }
}