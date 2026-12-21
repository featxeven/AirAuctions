package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.util.Messenger;
import com.ftxeven.airauctions.util.Placeholders;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

// 'placeholders' is what conditions and commands read. 'display' is the same with every value made safe to render
// as MiniMessage (typed text is data, never tags): what messages are written with. Wherever nothing is typed, they
// are the same map
public record ActionContext(Player viewer,
                            GuiSession session,
                            GuiManager manager,
                            Messenger messenger,
                            Map<String, String> placeholders,
                            Map<String, String> display,
                            Function<String, String> flagResolver,
                            String itemKey,
                            Logger logger
) {
    public String guiId() {
        return session.definition().id();
    }

    public Function<String, String> placeholderResolver() {
        return Placeholders.resolver(viewer, placeholders);
    }
}