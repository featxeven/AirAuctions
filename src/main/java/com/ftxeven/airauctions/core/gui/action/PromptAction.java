package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.action.ActionHandler;
import com.ftxeven.airauctions.core.gui.nav.Navigation;
import com.ftxeven.airauctions.core.message.Placeholders;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;

// '[key] <navigation params>': asks the player for a value with a prompt of guis/.prompts/, then opens a screen
// with it. '<valueKey>:<answer>' in the params skips the question
public final class PromptAction implements ActionHandler<ActionContext> {

    private final String prompt;
    private final String defaultTarget;
    private final @Nullable String valueKey;
    private final BiFunction<ActionContext, String, Optional<Map<String, Object>>> attributes;

    // 'attributes' turns the answer into what the opened screen starts with. Empty refuses the answer, and saying
    // why is up to it
    public PromptAction(String prompt,
                        String defaultTarget,
                        @Nullable String valueKey,
                        BiFunction<ActionContext, String, Optional<Map<String, Object>>> attributes) {
        this.prompt = prompt;
        this.defaultTarget = defaultTarget;
        this.valueKey = valueKey;
        this.attributes = attributes;
    }

    @Override
    public void execute(ActionContext context,
                        String args) {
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

        Consumer<String> submit = answer -> attributes.apply(context, answer).ifPresentOrElse(
                start -> plan.open(context, start),
                () -> context.manager().resume(context.viewer()));

        String value = params.value();

        if (value != null) {
            submit.accept(Placeholders.apply(context.viewer(), value, context.placeholders()));
        } else {
            context.manager().prompts().request(context, prompt, submit);
        }
    }
}