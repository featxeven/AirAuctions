package com.ftxeven.airauctions.core.gui.config;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

// Everything guis/shared.yml and guis/.templates/ share across GUIs
public record SharedConfig(GuiSettings defaults,
                           Map<String, String> aliases,
                           Map<TemplateKind, Map<String, ConfigurationSection>> templates
) {
    public SharedConfig {
        aliases = Map.copyOf(aliases);

        Map<TemplateKind, Map<String, ConfigurationSection>> copy = new EnumMap<>(TemplateKind.class);
        for (TemplateKind kind : TemplateKind.values()) {
            copy.put(kind, Map.copyOf(templates.getOrDefault(kind, Map.of())));
        }
        templates = Collections.unmodifiableMap(copy);
    }

    public enum TemplateKind {
        ITEM("item-templates", "item", ItemConfig.KEYS),
        DIALOG("dialog-templates", "dialog", DialogConfig.KEYS),
        BODY("body-templates", "body entry", Schemas.BodyFields.KEYS),
        INPUT("input-templates", "input", Schemas.InputFields.SCHEMA.keys()),
        BUTTON("button-templates", "button", Schemas.ButtonFields.SCHEMA.keys());

        private final String key;
        private final String label;
        private final Set<String> keys;

        TemplateKind(String key,
                     String label,
                     Set<String> keys) {
            this.key = key;
            this.label = label;
            this.keys = keys;
        }

        public String key() {
            return key;
        }

        public String label() {
            return label;
        }

        public Set<String> keys() {
            return keys;
        }

        public static @Nullable TemplateKind ofKey(String key) {
            for (TemplateKind kind : values()) {
                if (kind.key.equals(key)) {
                    return kind;
                }
            }

            return null;
        }
    }
}