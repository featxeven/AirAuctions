package com.ftxeven.airauctions.gui.action;

import com.ftxeven.airauctions.config.ConfigManager;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.service.ActionResult;
import com.ftxeven.airauctions.service.Eligibility;

import java.util.HashMap;
import java.util.Map;

// Why a click did nothing
final class Notices {

    private final ConfigManager configs;

    Notices(ConfigManager configs) {
        this.configs = configs;
    }

    void unavailable(ActionContext context) {
        send(context, "errors.item.unavailable", Map.of());
    }

    // says why when 'eligibility' is a refusal, and reports whether it was
    boolean denied(ActionContext context, Eligibility eligibility) {
        if (eligibility instanceof Eligibility.Denied denied) {
            send(context, denied.langKey(), denied.placeholders());
            return true;
        }

        return false;
    }

    void report(ActionContext context, ActionResult<?> result) {
        if (result instanceof ActionResult.Denied<?> denied) {
            send(context, denied.langKey(), denied.placeholders());
        }
    }

    private void send(ActionContext context, String langKey, Map<String, String> extra) {
        Map<String, String> placeholders = new HashMap<>(context.display());
        placeholders.putAll(extra);

        context.messenger().send(context.viewer(), configs.lang().get(langKey), placeholders);
    }
}