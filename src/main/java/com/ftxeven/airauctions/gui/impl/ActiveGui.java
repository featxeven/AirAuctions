package com.ftxeven.airauctions.gui.impl;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.ServiceManager;
import com.ftxeven.airauctions.service.listing.workflow.ReclaimService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;

public final class ActiveGui extends ListingGridGui {

    public static final String SELF_ID = "player/active";
    public static final String TARGET_ID = "target/active";

    public ActiveGui(ServiceManager services, ConfigManager configs, ListingGuiManager guis) {
        super(services, configs, guis);
    }

    @Override
    protected ListingScope scope() {
        return ListingScope.ACTIVE;
    }

    @Override
    protected Set<ListingScope> scopes(GuiSession session) {
        return activeGridScopes(session);
    }

    @Override
    protected @Nullable ReclaimService.ReclaimKind reclaimKind() {
        return services.listings().slotScopes().contains(ListingScope.EXPIRED) ? ReclaimService.ReclaimKind.CLAIM : null;
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        UUID owner = owner(viewer, session);
        boolean merged = owner != null && scopes(session).contains(ListingScope.EXPIRED);
        int expired = merged ? services.listings().count(owner, ListingScope.EXPIRED) : 0;
        session.placeholders().put("expired_listings", String.valueOf(expired));
    }
}