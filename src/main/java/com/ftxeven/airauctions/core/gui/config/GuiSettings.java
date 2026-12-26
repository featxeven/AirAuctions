package com.ftxeven.airauctions.core.gui.config;

import com.ftxeven.airauctions.core.gui.prompt.PromptType;
import org.jetbrains.annotations.Nullable;

import java.util.List;

// A GUI's settings, grouped the way they are written: what applies to the inventory renderer,
// what applies to the dialog renderer, and how text prompts are asked
public record GuiSettings(Renderer renderer,
                          @Nullable String fallback,
                          Inventory inventory,
                          Dialog dialog,
                          Prompt prompt
) {

    // what every value resolves to when nothing sets it. shared.yml 'defaults' layer on top of this
    public static final GuiSettings DEFAULT = new GuiSettings(
            Renderer.INVENTORY,
            null,
            new Inventory(
                    "",
                    true,
                    true,
                    0,
                    false,
                    0,
                    false,
                    -1,
                    List.of(),
                    List.of()),
            new Dialog(
                    "",
                    true,
                    true,
                    true,
                    Dialog.AfterAction.NONE,
                    200,
                    -1,
                    0),
            new Prompt(
                    PromptType.DIALOG,
                    PromptType.CHAT)
    );

    // Whether the GUI is on, for the renderer it is set to use
    public boolean enabled() {
        return renderer == Renderer.DIALOG ? dialog.enabled() : inventory.enabled();
    }

    // the most pages the GUI can have when 'shownAs' draws it, 0 for no limit
    public int pageLimit(Renderer shownAs) {
        return shownAs == Renderer.DIALOG ? dialog.pages() : inventory.pages();
    }

    // -1 is off, and so is anything else below 1: the scheduler would refuse it as a period
    private static int period(int ticks) {
        return ticks < 1 ? -1 : ticks;
    }

    public enum Renderer {
        INVENTORY,
        DIALOG
    }

    // 'rows' is 0 for a GUI that has no inventory side
    public record Inventory(String title,
                            boolean enabled,
                            boolean trimLore,
                            int rows,
                            boolean hidePlayerInventory,
                            int pages,
                            boolean forceReopen,
                            int refreshInterval,
                            List<String> openActions,
                            List<String> closeActions
    ) {
        // the player's main inventory and hotbar
        public static final int PLAYER_SLOTS = 36;

        public Inventory {
            refreshInterval = period(refreshInterval);
            openActions = List.copyOf(openActions);
            closeActions = List.copyOf(closeActions);
        }

        // how many slots items can be placed on
        public int size() {
            return rows * 9 + (hidePlayerInventory ? PLAYER_SLOTS : 0);
        }
    }

    public record Dialog(String title,
                         boolean enabled,
                         boolean trimLore,
                         boolean canClose,
                         AfterAction afterAction,
                         int actionTimeout,
                         int refreshInterval,
                         int pages
    ) {
        public Dialog {
            refreshInterval = period(refreshInterval);
        }

        public enum AfterAction {
            NONE,
            CLOSE,
            WAIT_FOR_RESPONSE
        }
    }

    // 'fallback' is the method used by clients that can't show dialogs (CHAT or SIGN)
    public record Prompt(PromptType type,
                         PromptType fallback
    ) {
    }
}