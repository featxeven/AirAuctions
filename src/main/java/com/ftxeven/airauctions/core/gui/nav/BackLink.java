package com.ftxeven.airauctions.core.gui.nav;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

// where "back" goes from a screen: the screen, how it was reached, and the link behind it
public record BackLink(ScreenKey screen,
                       List<String> originChain,
                       Function<String, String> flagResolver,
                       Map<String, Object> arguments,
                       @Nullable BackLink previous) {
    public BackLink {
        arguments = Map.copyOf(arguments);
    }
}