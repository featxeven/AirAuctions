package com.ftxeven.airauctions.core.gui.nav;

import com.ftxeven.airauctions.core.gui.GuiManager;
import com.ftxeven.airauctions.core.gui.GuiSession;
import com.ftxeven.airauctions.core.gui.OpenOptions;
import com.ftxeven.airauctions.core.gui.action.ActionArgs;
import com.ftxeven.airauctions.core.gui.action.ActionContext;
import com.ftxeven.airauctions.util.Placeholders;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// The 'gui:/page:/target:/<kind>:<dimension>:<value>' + 'restore:<...>' syntax shared by every action that navigates
// forward, and how it resolves into a Plan: the one place a destination screen, its state and its history are worked out
public final class Navigation {

    private static final Pattern RESTORE_BLOCK = Pattern.compile("restore:<([^>]*)>", Pattern.CASE_INSENSITIVE);

    private Navigation() {
    }

    public record Params(@Nullable String guiId,
                         @Nullable String page,
                         @Nullable String target,
                         boolean context,
                         boolean replace,
                         @Nullable String value,
                         Map<String, String> dimensions,
                         boolean restoreSpecified,
                         @Nullable String restorePage,
                         Map<String, String> restoreDimensions
    ) {
        // back always resumes the screen where it was left
        public static Params resume() {
            return new Params(null, "resume", null, false, false, null, Map.of(), false, null, Map.of());
        }

        public boolean hasForwardParams() {
            return guiId != null || page != null || target != null || replace || !dimensions.isEmpty();
        }
    }

    // where a navigation ends up: the screen and the state it opens with, the history it opens with, and the page
    // numbers shown where it came from, for a destination that has no pages of its own
    public record Plan(ScreenKey screen,
                       ScreenState state,
                       @Nullable BackLink back,
                       List<String> chain,
                       GuiSession.Pagination origin
    ) {
        public void open(ActionContext context, Map<String, Object> extra) {
            Map<String, Object> arguments = new LinkedHashMap<>(extra);
            arguments.put(GuiSession.ATTR_ORIGIN_PAGINATION, origin);

            context.manager().open(
                    context.viewer(),
                    screen.guiId(),
                    new LinkedHashMap<>(context.session().placeholders()),
                    OpenOptions.forScreen(context.flagResolver(), screen, state, back, chain, arguments)
            );
        }
    }

    // Back

    // [back] and [open] context:true. With no history, the GUI closes
    public static void back(GuiManager manager, Player viewer) {
        GuiSession session = manager.session(viewer);

        if (session == null) {
            return;
        }

        BackLink link = session.navBack();

        if (link == null) {
            manager.close(viewer);
            return;
        }

        ActionContext context = manager.context(
                viewer, session, "<back>", session.placeholders(), session.flagResolver());
        ScreenState state = state(context, link.screen(), ScreenState.liveStateOf(session), Params.resume());

        manager.open(
                viewer,
                link.screen().guiId(),
                new LinkedHashMap<>(session.placeholders()),
                OpenOptions.forScreen(link.flagResolver(), link.screen(), state, link.previous(),
                        link.originChain(), link.arguments())
        );
    }

    // Parsing

    public static Params parse(@Nullable String raw,
                               ActionContext context) {
        return parse(raw, context, null);
    }

    // 'valueKey' is a key that carries the answer to a prompt inline
    public static Params parse(@Nullable String raw,
                               ActionContext context,
                               @Nullable String valueKey) {
        String args = raw == null ? "" : raw;
        Draft draft = new Draft();
        Matcher restore = RESTORE_BLOCK.matcher(args);

        if (restore.find()) {
            draft.restoreSpecified = true;

            for (String entry : restore.group(1).split(",")) {
                if (!entry.isBlank()) {
                    restoreToken(draft, entry.trim(), context);
                }
            }

            args = args.substring(0, restore.start()) + args.substring(restore.end());
        }

        for (String token : ActionArgs.split(args.trim())) {
            token(draft, token, valueKey, context);
        }

        return draft.build();
    }

    private static void token(Draft draft, String token,
                              @Nullable String valueKey,
                              ActionContext context) {
        int sep = token.indexOf(':');

        if (sep <= 0) {
            context.logger().warning("Malformed navigation param '" + token + "'");
            return;
        }

        String key = token.substring(0, sep).toLowerCase(Locale.ROOT);
        String rest = token.substring(sep + 1);

        if (key.equals(valueKey)) {
            draft.value = ActionArgs.unquote(rest);
            return;
        }

        switch (key) {
            case "gui" -> draft.guiId = rest;
            case "page" -> draft.page = rest;
            case "target" -> draft.target = rest;
            case "context" -> draft.context = Boolean.parseBoolean(rest);
            case "replace" -> draft.replace = Boolean.parseBoolean(rest);
            default -> dimension(draft.dimensions, key, rest, context);
        }
    }

    private static void restoreToken(Draft draft,
                                     String entry,
                                     ActionContext context) {
        int sep = entry.indexOf(':');

        if (sep <= 0) {
            context.logger().warning("Malformed restore entry '" + entry + "'");
            return;
        }

        String key = entry.substring(0, sep).toLowerCase(Locale.ROOT);
        String rest = entry.substring(sep + 1);

        if (key.equals("page")) {
            draft.restorePage = rest;
        } else {
            dimension(draft.restoreDimensions, key, rest, context);
        }
    }

    private static void dimension(Map<String, String> target,
                                  String kind,
                                  String rest,
                                  ActionContext context) {
        int sep = rest.indexOf(':');

        if (sep <= 0) {
            context.logger().warning("Navigation param is missing ':<value>' in '" + kind + ":" + rest + "'");
            return;
        }

        target.put(kind + "-" + rest.substring(0, sep).toLowerCase(Locale.ROOT), rest.substring(sep + 1));
    }

    private static final class Draft {
        String guiId;
        String page;
        String target;
        String value;
        String restorePage;
        boolean context;
        boolean replace;
        boolean restoreSpecified;
        final Map<String, String> dimensions = new LinkedHashMap<>();
        final Map<String, String> restoreDimensions = new LinkedHashMap<>();

        Params build() {
            return new Params(
                    guiId,
                    page,
                    target,
                    context,
                    replace,
                    value,
                    dimensions,
                    restoreSpecified,
                    restorePage,
                    restoreDimensions);
        }
    }

    // Resolution

    // 'destination' is the gui id to open, 'tail' the id its history is extended with. 'replaceHistory' puts the
    // destination in the current screen's place in the history instead of on top of it
    public static Plan plan(ActionContext context,
                            Params params,
                            String destination,
                            String tail,
                            boolean replaceHistory) {
        GuiSession current = context.session();
        ScreenState live = ScreenState.liveStateOf(current);

        restore(context, live, params);

        ScreenKey screen = screen(context, destination, current.screenKey(), params);
        ScreenState state = state(context, screen, live, params);

        return new Plan(
                screen,
                state,
                replaceHistory ? current.navBack() : current.backLink(),
                replaceHistory ? current.originChain() : current.forwardChain(tail),
                current.pagination()
        );
    }

    // 'restore:<...>' pins ONLY the named fields into the current screen's own locked context
    public static void restore(ActionContext context,
                               Params params) {
        restore(context, ScreenState.liveStateOf(context.session()), params);
    }

    private static void restore(ActionContext context, ScreenState live, Params params) {
        if (!params.restoreSpecified()) {
            return;
        }

        GuiSession current = context.session();
        Integer page = params.restorePage() == null
                ? null
                : ActionArgs.resolvePage(live.page(), current.totalPages(), params.restorePage().trim(),
                context.logger(), "restore:<page:> block");

        Map<String, String> attributes = new LinkedHashMap<>();

        params.restoreDimensions().forEach((key, value) -> {
            String resolved = value.equalsIgnoreCase("current")
                    ? live.attributes().get(key)
                    : Placeholders.apply(context.viewer(), value, context.placeholders());

            if (resolved != null) {
                attributes.put(key, resolved);
            }
        });

        context.manager().memory().lock(context.viewer().getUniqueId(), current.screenKey(), page, attributes);
    }

    // expands placeholders in the destination gui id and resolves its target
    public static ScreenKey screen(ActionContext context,
                                   String guiId,
                                   ScreenKey current,
                                   Params params) {
        String resolved = Placeholders.apply(context.viewer(), guiId, context.placeholders());
        UUID target = params.target() != null ? target(params.target(), current.target(), context) : null;

        return new ScreenKey(resolved, target);
    }

    // Resolves the destination's state field by field.
    public static ScreenState state(ActionContext context,
                                    ScreenKey destination,
                                    ScreenState sourceLive,
                                    Params params) {
        UUID viewer = context.viewer().getUniqueId();
        ScreenMemory memory = context.manager().memory();
        ScreenMemory.Locked locked = memory.takeLocked(viewer, destination);
        ScreenState last = memory.live(viewer, destination);

        int page = page(params.page(), locked.page(), last.page(), sourceLive.page(), context);

        Map<String, String> attributes = params.replace()
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(sourceLive.attributes());

        params.dimensions().forEach((key, value) -> {
            if (!value.equalsIgnoreCase("current")) {
                attributes.put(key, Placeholders.apply(context.viewer(), value, context.placeholders()));
            }
        });
        attributes.putAll(locked.attributes());

        return new ScreenState(page, attributes);
    }

    // An explicit step wins, then a page pinned by restore:<page:...>, then the page being left. 'page:resume' swaps
    // that last fallback for the page the destination itself was last on (1 if it was never open)
    private static int page(@Nullable String override,
                            @Nullable Integer lockedPage,
                            int cachedPage,
                            int sourcePage,
                            ActionContext context) {
        if (override != null && !override.equalsIgnoreCase("current")) {
            String step = override.trim();

            if (step.equalsIgnoreCase("resume")) {
                return lockedPage != null ? lockedPage : cachedPage;
            }

            Integer resolved = pageStep(sourcePage, step, context);

            if (resolved != null) {
                return resolved;
            }
        }

        return lockedPage != null ? lockedPage : sourcePage;
    }

    private static @Nullable Integer pageStep(int base,
                                              String step,
                                              ActionContext context) {
        return switch (step.toLowerCase(Locale.ROOT)) {
            case "first" -> 1;
            case "next" -> base + 1;
            case "previous" -> Math.max(1, base - 1);
            case "last" -> {
                context.logger().warning("'page:last' isn't supported for a forward gui: target - "
                        + "the destination's page count isn't known until it's open");
                yield null;
            }
            default -> {
                try {
                    yield Math.max(1, Integer.parseInt(step));
                } catch (NumberFormatException e) {
                    context.logger().warning("Invalid 'page:" + step + "', expected first/next/previous/resume or a number");
                    yield null;
                }
            }
        };
    }

    private static @Nullable UUID target(String override,
                                         @Nullable UUID fallback,
                                         ActionContext context) {
        if (override.equalsIgnoreCase("current")) {
            return fallback;
        }

        String resolved = Placeholders.apply(context.viewer(), override, context.placeholders()).trim();

        if (resolved.equalsIgnoreCase("self") || resolved.equalsIgnoreCase("viewer")) {
            return context.viewer().getUniqueId();
        }

        try {
            return UUID.fromString(resolved);
        } catch (IllegalArgumentException e) {
            UUID byName = context.manager().resolvePlayerName(resolved);

            if (byName == null) {
                context.logger().warning("Could not resolve target '" + override + "' to a uuid");
            }

            return byName != null ? byName : fallback;
        }
    }
}