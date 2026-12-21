package com.ftxeven.airauctions.core.gui.prompt;

import java.util.Locale;

public enum PromptType {
    CHAT,
    SIGN,
    DIALOG;

    public String file() {
        return name().toLowerCase(Locale.ROOT) + ".yml";
    }
}