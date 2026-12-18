package com.ftxeven.airauctions.gui.impl;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.ServiceManager;
import org.bukkit.entity.Player;

import java.util.Set;
import java.util.UUID;

public final class ActiveGui extends ListingGridGui {

    public static final String SELF_ID = "player/active";
    public static final String TARGET_ID = "target/active";

    public ActiveGui(ServiceManager services,
                     ConfigManager configs,
                     ListingGuiManager guis) {
        super(services, configs, guis);
    }

    @Override
    protected ListingScope scope() {
        return ListingScope.ACTIVE;
    }

    @Override
    protected Set<ListingScope> scopes(GuiSession session) {
        return services.listings().activeGridScopes();
    }

    @Override
    public void prepare(Player viewer,
                        GuiSession session) {
        super.prepare(viewer, session);

        UUID owner = owner(viewer, session);
        Set<ListingScope> drawn = scopes(session);

        for (ListingScope scope : ListingScope.values()) {
            if (scope == ListingScope.ACTIVE) {
                continue;
            }

            int count = owner != null && drawn.contains(scope)
                    ? services.listings().count(owner, scope)
                    : 0;

            session.placeholders().put(slotKind(scope) + "_listings", String.valueOf(count));
        }
    }
}