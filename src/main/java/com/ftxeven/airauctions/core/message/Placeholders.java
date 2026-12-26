package com.ftxeven.airauctions.core.message;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// fills a text: '<ref:name>' first, then '{key}', then '%key%'. What isn't in the given map goes to PlaceholderAPI,
// and what nothing knows stays as written
public final class Placeholders {

    // a zero-width character, put where typed text would be read as a tag or a placeholder
    public static final char BREAK = '\u200C';

    private static final Pattern PERCENT = Pattern.compile("%([a-zA-Z0-9_]+)%");
    private static final Pattern BRACED = Pattern.compile("\\{([a-zA-Z0-9_]+)}");
    private static final Pattern HAS_PERMISSION = Pattern.compile("has_permission_(.+)", Pattern.CASE_INSENSITIVE);

    private static volatile ReferenceExpander references = ReferenceExpander.EMPTY;

    private Placeholders() {
    }

    // References

    public static void references(ReferenceExpander expander) {
        references = expander;
    }

    public static String expandReferences(String line) {
        return references.expand(line);
    }

    // Filling

    public static String apply(@Nullable CommandSender viewer,
                               String line,
                               Map<String, String> placeholders) {
        return percent(viewer, braced(viewer, expandReferences(line), placeholders), placeholders);
    }

    // one placeholder by its key, as conditions read them, plus 'has_permission_<node>'
    public static Function<String, String> resolver(@Nullable CommandSender viewer,
                                                    Map<String, String> placeholders) {
        return key -> {
            Matcher permission = HAS_PERMISSION.matcher(key);

            return permission.matches()
                    ? String.valueOf(viewer != null && viewer.hasPermission(permission.group(1)))
                    : apply(viewer, "%" + key + "%", placeholders);
        };
    }

    // PlaceholderAPI placeholders in text, as seen by context. Untouched without the plugin
    public static String papi(@Nullable OfflinePlayer context,
                              String text) {
        return text.indexOf('%') >= 0 && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")
                ? PlaceholderAPI.setPlaceholders(context, text)
                : text;
    }

    // what a player typed, made safe to render however often it is filled
    public static String typed(String value) {
        return value.replace("<", "<" + BREAK).replace("%", "%" + BREAK).replace("{", "{" + BREAK);
    }

    // Internals

    // '{key}' is a '%key%' that can sit inside another placeholder
    private static String braced(@Nullable CommandSender viewer,
                                 String text,
                                 Map<String, String> placeholders) {
        if (text.indexOf('{') < 0) {
            return text;
        }

        return BRACED.matcher(text).replaceAll(match -> {
            String token = "%" + match.group(1) + "%";
            String filled = percent(viewer, token, placeholders);

            // nothing by that name: what was written stays, such as the '{3}' of a regex
            return Matcher.quoteReplacement(filled.equals(token) ? match.group() : filled);
        });
    }

    private static String percent(@Nullable CommandSender viewer,
                                  String text,
                                  Map<String, String> placeholders) {
        if (text.indexOf('%') < 0) {
            return text;
        }

        OfflinePlayer context = viewer instanceof OfflinePlayer offline ? offline : null;
        Matcher matcher = PERCENT.matcher(text);
        StringBuilder result = new StringBuilder(text.length());
        int last = 0;

        while (matcher.find()) {
            String value = lookup(viewer, matcher.group(1), placeholders);

            if (value != null) {
                // PlaceholderAPI only sees what is written between values, never a value filled in
                result.append(papi(context, text.substring(last, matcher.start()))).append(value);
                last = matcher.end();
            }
        }

        return result.append(papi(context, text.substring(last))).toString();
    }

    private static @Nullable String lookup(@Nullable CommandSender viewer,
                                           String key,
                                           Map<String, String> placeholders) {
        String exact = placeholders.get(key);

        if (exact != null) {
            return exact;
        }

        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }

        return key.equalsIgnoreCase("player") && viewer instanceof Player player
                ? player.getName()
                : null;
    }
}