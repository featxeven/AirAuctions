package com.ftxeven.airauctions.gui.impl;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.gui.ListingGuiManager;
import com.ftxeven.airauctions.model.ListingScope;
import com.ftxeven.airauctions.service.ServiceManager;

public final class StorageGui extends ListingGridGui {

    public static final String SELF_ID = "player/storage";
    public static final String TARGET_ID = "target/storage";

    public StorageGui(ServiceManager services,
                      ConfigManager configs,
                      ListingGuiManager guis) {
        super(services, configs, guis);
    }

    @Override
    protected ListingScope scope() {
        return ListingScope.STORAGE;
    }
}