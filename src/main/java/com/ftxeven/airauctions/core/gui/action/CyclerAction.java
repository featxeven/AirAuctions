package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.action.ActionArgs;
import com.ftxeven.airauctions.core.action.ActionHandler;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.message.Placeholders;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

// '[key] by:<dimension> to:<value|next|previous|first|last|N>': moves a value of the session through its options
public abstract class CyclerAction implements ActionHandler<ActionContext> {

    private final String name;

    protected CyclerAction(String name) {
        this.name = name;
    }

    @Override
    public final void execute(ActionContext context,
                              String args) {
        Map<String, String> parsed = ActionArgs.parse(args);
        parsed.replaceAll((key, value) -> Placeholders.apply(context.viewer(), value, context.placeholders()));

        String dimension = parsed.get("by");
        String to = parsed.get("to");

        if (dimension == null || to == null) {
            context.logger().warning("[" + name + "] action requires both 'by:' and 'to:' (got '" + args + "')");
            return;
        }

        String attribute = attributeFor(dimension);
        if (attribute == null) {
            context.logger().warning("[" + name + "] action has unknown dimension 'by:" + dimension + "'");
            return;
        }

        GuiSession session = context.session();
        List<String> keys = optionsFor(session, dimension);
        if (keys == null || keys.isEmpty()) {
            return;
        }

        String current = session.attribute(attribute, String.class);
        String next = keys.contains(to)
                ? to
                : ActionArgs.resolve(keys, current, to, context.logger(), "[" + name + "] action (by:" + dimension + ")");
        if (next == null) {
            return;
        }

        session.attribute(attribute, next);
        context.manager().refresh(context.viewer());
    }

    protected abstract @Nullable String attributeFor(String dimension);

    protected abstract @Nullable List<String> optionsFor(GuiSession session,
                                                         String dimension);
}