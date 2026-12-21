package com.ftxeven.airauctions.core.gui.action;

import com.ftxeven.airauctions.core.command.CommandExecution;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.config.GuiSettings;
import com.ftxeven.airauctions.core.gui.nav.Navigation;
import com.ftxeven.airauctions.util.Placeholders;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// The actions every GUI has. A plugin adds its own to the same Actions.
public final class BuiltinActions {

    private static final Pattern TIMED_PARAM = Pattern.compile("<[a-zA-Z]+:([^>]*)>");

    private BuiltinActions() {
    }

    public static void install(Actions registry) {
        registry
                .register("close", (ctx, args) -> ctx.manager().close(ctx.viewer()))
                .register("refresh", (ctx, args) -> ctx.manager().refresh(ctx.viewer()))
                .register("back", (ctx, args) -> ctx.manager().openBack(ctx.viewer()))
                .register("page", BuiltinActions::page)
                .register("open", BuiltinActions::open)
                .register("message", (ctx, args) -> ctx.messenger().send(ctx.viewer(), List.of(args), ctx.display()))
                .register("broadcast", (ctx, args) -> ctx.messenger().broadcast(List.of(args), ctx.display()))
                .register("player", Action.awaited((ctx, args) ->
                        CommandExecution.asPlayer(ctx.viewer(), Placeholders.apply(ctx.viewer(), args, ctx.placeholders()))))
                .register("console", Action.awaited((ctx, args) ->
                        CommandExecution.asConsole(Placeholders.apply(ctx.viewer(), args, ctx.placeholders()))))
                .register("sound", (ctx, args) ->
                        send(ctx, "<sound:" + args.trim().replaceAll("\\s+", ":") + ">"))
                .register("actionbar", (ctx, args) -> send(ctx, simpleTag("actionbar", args)))
                // inherits timing from a preceding [title] on the same action list
                .register("subtitle", (ctx, args) -> send(ctx, simpleTag("subtitle", args)))
                // [title] text  OR  [title] 'text' <fadeIn:#> <stay:#> <fadeOut:#>
                .register("title", (ctx, args) -> send(ctx, timedTag("title", args, 3)))
                // [bossbar] text  OR  [bossbar] 'text' <duration:#> <color:TYPE> <overlay:TYPE> <progress:#> <countdown:BOOL>
                .register("bossbar", (ctx, args) -> send(ctx, timedTag("bossbar", args, 5)));
    }

    private static void send(ActionContext ctx,
                             String tag) {
        ctx.messenger().send(ctx.viewer(), List.of(tag), ctx.display());
    }

    // [page] to:previous|next|first|last|N
    private static void page(ActionContext ctx,
                             String args) {
        GuiSession session = ctx.session();

        if (session.renderer() != GuiSettings.Renderer.INVENTORY) {
            ctx.logger().warning("[page] only exists in inventory GUIs, ignoring it on item '" + ctx.itemKey()
                    + "' in GUI '" + ctx.guiId() + "'");
            return;
        }

        String to = ActionArgs.parse(args).get("to");

        if (to == null) {
            ctx.logger().warning("[page] action requires 'to:' (previous/next/first/last/N), got '" + args + "'");
            return;
        }

        Integer next = ActionArgs.resolvePage(session.page(), session.totalPages(), to.trim(), ctx.logger(), "[page] action");

        if (next != null) {
            session.page(next);
            ctx.manager().refresh(ctx.viewer());
        }
    }

    // [open] gui:<id> <optional params>  -  forward navigation
    // [open] context:true                -  back navigation (same as [back])
    private static void open(ActionContext ctx,
                             String args) {
        Navigation.Params params = Navigation.parse(args, ctx);

        if (params.context()) {
            Navigation.restore(ctx, params);

            if (params.hasForwardParams()) {
                ctx.logger().warning("[open] action mixes 'context:true' with forward-navigation params ('" + args
                        + "'), the params are ignored");
            }

            ctx.manager().openBack(ctx.viewer());
            return;
        }

        if (params.guiId() == null) {
            ctx.logger().warning("[open] action requires 'gui:<id>' (or 'context:true'), got '" + args + "'");
            return;
        }

        // 'replace:true' puts the destination in the current screen's place in the history, so going back from it
        // lands wherever going back from the current screen would have.
        Navigation
                .plan(ctx, params, params.guiId(), ctx.guiId(), params.replace())
                .open(ctx, Map.of());
    }

    private static String simpleTag(String tagName,
                                    String message) {
        return "<" + tagName + ":'" + ActionArgs.escape(message) + "'>";
    }

    private static String timedTag(String tagName,
                                   String args,
                                   int expectedParams) {
        String trimmed = args.trim();
        String message = trimmed;
        String paramBlock = "";

        if (trimmed.startsWith("'")) {
            int closingQuote = ActionArgs.closingQuoteIndex(trimmed, 0);

            if (closingQuote >= 0) {
                message = ActionArgs.unescape(trimmed.substring(1, closingQuote));
                paramBlock = trimmed.substring(closingQuote + 1);
            }
        }

        List<String> params = new ArrayList<>();
        Matcher matcher = TIMED_PARAM.matcher(paramBlock);

        while (matcher.find()) {
            params.add(matcher.group(1));
        }

        while (params.size() < expectedParams) {
            params.add("");
        }

        StringBuilder tag = new StringBuilder("<").append(tagName).append(":'").append(ActionArgs.escape(message)).append('\'');

        params.forEach(param -> tag.append(':').append(param));

        return tag.append('>').toString();
    }
}