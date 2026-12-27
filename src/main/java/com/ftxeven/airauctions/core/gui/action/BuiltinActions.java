package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.action.ActionArgs;
import com.ftxeven.airauctions.core.action.CommonActions;
import com.ftxeven.airauctions.core.command.argument.Targets;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.config.DialogConfig;
import com.ftxeven.airauctions.core.gui.nav.Navigation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

// the actions every GUI has. A plugin adds its own to the same Actions
public final class BuiltinActions {

    private BuiltinActions() {
    }

    public static void install(Actions registry,
                               Targets targets) {
        CommonActions.all(targets).forEach(registry::register);

        registry
                .register("close", (ctx, args) -> ctx.manager().close(ctx.viewer()))
                .register("refresh", (ctx, args) -> ctx.manager().refresh(ctx.viewer()))
                .register("back", BuiltinActions::back)
                .register("page", BuiltinActions::page)
                .register("state", state())
                .register("open", BuiltinActions::open)
                .mark(Actions.Trait.LEAVES, "close", "back", "open")
                .mark(Actions.Trait.ELEVATED, "console");
    }

    // [back] <optional restore:<...>>
    private static void back(ActionContext ctx,
                             String args) {
        Navigation.Params params = Navigation.parse(args, ctx, null);

        if (params.hasForwardParams()) {
            ctx.logger().warning("[back] only takes 'restore:<...>', ignoring the other params of '" + args + "'");
        }

        Navigation.restore(ctx, params);
        ctx.manager().openBack(ctx.viewer());
    }

    // [page] to:previous|next|first|last|N
    private static void page(ActionContext ctx,
                             String args) {
        GuiSession session = ctx.session();
        String to = ActionArgs.parse(args).get("to");

        if (to == null) {
            ctx.logger().warning("[page] action requires 'to:' (previous/next/first/last/N), got '" + args + "'");
            return;
        }

        Integer next = ActionArgs.resolvePage(
                session.page(), session.totalPages(), to.trim(), ctx.logger(), "[page] action");

        if (next != null) {
            session.page(next);
            ctx.manager().refresh(ctx.viewer());
        }
    }

    // [state] by:<key> to:<value|next|previous|first|last|N>, over what a dialog declares under 'dialog.state'
    private static CyclerAction state() {
        return new CyclerAction("state") {
            @Override
            protected String attributeFor(String key) {
                return DialogConfig.stateAttribute(key.toLowerCase(Locale.ROOT));
            }

            @Override
            protected @Nullable List<String> optionsFor(GuiSession session, String key) {
                DialogConfig dialog = session.definition().dialog();

                return dialog != null ? dialog.state().get(key.toLowerCase(Locale.ROOT)) : null;
            }
        };
    }

    // [open] gui:<id> <optional params>
    private static void open(ActionContext ctx,
                             String args) {
        Navigation.Params params = Navigation.parse(args, ctx, null);

        if (params.guiId() == null) {
            ctx.logger().warning("[open] action requires 'gui:<id>', got '" + args + "'");
            return;
        }

        // 'replace:true' puts the destination in the current screen's place in the history
        Navigation
                .plan(ctx, params, params.guiId(), ctx.guiId(), params.replace())
                .open(ctx, Map.of());
    }
}