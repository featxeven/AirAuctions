package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.gui.nav.Navigation;
import com.ftxeven.airauctions.util.Placeholders;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Function;

// '[key] <navigation params>': asks the player for a value with a prompt of guis/.prompts/, then opens a screen
// with it. '<valueKey>:<answer>' in the params skips the question
public final class PromptAction implements Action {

    private final String prompt;
    private final String defaultTarget;
    private final @Nullable String valueKey;
    private final Function<String, Map<String, Object>> attributes;

    // 'attributes' turns the answer into what the opened screen starts with
    public PromptAction(String prompt,
                        String defaultTarget,
                        @Nullable String valueKey,
                        Function<String, Map<String, Object>> attributes) {
        this.prompt = prompt;
        this.defaultTarget = defaultTarget;
        this.valueKey = valueKey;
        this.attributes = attributes;
    }

    @Override
    public void execute(ActionContext context, String args) {
        Navigation.Params params = Navigation.parse(args, context, valueKey);
        String current = context.guiId();
        String given = params.guiId();

        // Asked again from the destination itself, it is refined in place instead of stacked
        Navigation.Plan plan = Navigation.plan(
                context,
                params,
                given != null ? given : defaultTarget,
                given != null ? given : current,
                given == null && current.equals(defaultTarget));

        String value = params.value();

        if (value != null) {
            plan.open(context, attributes.apply(Placeholders.apply(context.viewer(), value, context.placeholders())));
            return;
        }

        context.manager().prompts().request(context, prompt, answer -> plan.open(context, attributes.apply(answer)));
    }
}