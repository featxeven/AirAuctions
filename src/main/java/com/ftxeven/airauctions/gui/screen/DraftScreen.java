package com.ftxeven.airauctions.gui.screen;

import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.economy.EconomyProvider;
import com.ftxeven.airauctions.gui.ListingDraft;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.gui.SessionKeys;
import com.ftxeven.airauctions.gui.action.AmountAction;
import com.ftxeven.airauctions.gui.render.ListingOptions;
import com.ftxeven.airauctions.model.ListingType;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

public final class DraftScreen extends ListingScreen {

    public DraftScreen(ListingGuiManager guis) {
        super(guis);
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        ListingDraft draft = session.attribute(SessionKeys.DRAFT, ListingDraft.class);

        if (draft == null) {
            return;
        }

        Map<String, String> economies = ListingOptions.economy(configs, false);
        String economy = selectEconomy(session, draft, economies);
        EconomyProvider provider = services.economy().get(economy).orElse(null);

        session.attribute(SessionKeys.PROVIDER, provider);

        if (provider == null) {
            return;
        }

        session.placeholders().putAll(guis.placeholders().forDraft(viewer, draft, provider));
        writeCycler(session, "filter", "economy", economies, economy, null);
        session.flagResolver(guis.flags().forDraft(viewer, draft.toFlagDraft(provider)));

        session.attribute(SessionKeys.AMOUNT_EDITOR, AmountAction.Editor.money(
                guis,
                draft.type() == ListingType.AUCTION ? "price" : "initial-price",
                draft::price,
                draft::price,
                () -> provider,
                () -> true));
    }

    @Override
    protected @Nullable Featured featured(Player viewer, GuiSession session) {
        ListingDraft draft = session.attribute(SessionKeys.DRAFT, ListingDraft.class);
        EconomyProvider provider = session.attribute(SessionKeys.PROVIDER, EconomyProvider.class);

        if (draft == null || provider == null) {
            return null;
        }

        return new Featured(
                template(layout(session).listing(), null),
                draft.asStack(),
                guis.placeholders().forDraft(viewer, draft, provider),
                guis.flags().forDraft(viewer, draft.toFlagDraft(provider)));
    }

    // the economy the seller cycled to, kept valid and written back to the draft
    private static String selectEconomy(GuiSession session,
                                        ListingDraft draft,
                                        Map<String, String> economies) {
        String key = SessionKeys.filter("economy");
        String selected = session.attribute(key, String.class);

        if (selected == null) {
            selected = draft.economyId();
        }

        if (!economies.containsKey(selected)) {
            selected = economies.isEmpty() ? draft.economyId() : economies.keySet().iterator().next();
        }

        session.attribute(key, selected);
        draft.economyId(selected);

        return selected;
    }
}