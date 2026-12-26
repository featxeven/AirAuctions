package com.ftxeven.airauctions.gui.action;

import com.ftxeven.airauctions.core.action.ActionHandler;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.core.gui.action.CyclerAction;
import com.ftxeven.airauctions.model.ListingDraft;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

// [filter] by:category|type|economy to:next|previous|first|last|N
// [sort]   by:active|unclaimed|history to:next|previous|first|last|N
final class CyclerActions {

    private CyclerActions() {
    }

    static ActionHandler<ActionContext> filter(ListingGuiManager guis) {
        return new CyclerAction("filter") {
            @Override
            protected @Nullable String attributeFor(String dimension) {
                String key = dimension.toLowerCase(Locale.ROOT);
                return ListingOptions.FILTERS.contains(key) ? SessionKeys.filter(key) : null;
            }

            @Override
            protected @Nullable List<String> optionsFor(GuiSession session, String dimension) {
                String key = dimension.toLowerCase(Locale.ROOT);

                if (guis.layouts().of(session.definition()).filters().isExcluded(key)) {
                    return null;
                }

                // a new listing needs one real economy, so "all" isn't offered there
                if (key.equals("economy") && session.attribute(SessionKeys.DRAFT, ListingDraft.class) != null) {
                    return List.copyOf(ListingOptions.economy(guis.configs(), false).keySet());
                }

                return List.copyOf(ListingOptions.filters(guis.configs(), key).keySet());
            }
        };
    }

    static ActionHandler<ActionContext> sort(ListingGuiManager guis) {
        return new CyclerAction("sort") {
            @Override
            protected @Nullable String attributeFor(String dimension) {
                String key = dimension.toLowerCase(Locale.ROOT);
                return ListingOptions.isSortDimension(key) ? SessionKeys.sort(key) : null;
            }

            @Override
            protected @Nullable List<String> optionsFor(GuiSession session, String dimension) {
                String key = dimension.toLowerCase(Locale.ROOT);

                // only the dimension this screen is sorting by right now
                if (!key.equals(session.attribute(SessionKeys.SORT_DIMENSION, String.class))
                        || guis.layouts().of(session.definition()).sorts().isExcluded(key)) {
                    return null;
                }

                return List.copyOf(ListingOptions.sorts(guis.configs(), key).keySet());
            }
        };
    }
}