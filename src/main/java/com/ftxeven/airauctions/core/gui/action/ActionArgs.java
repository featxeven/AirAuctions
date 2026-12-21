package com.ftxeven.airauctions.core.gui.action;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

public final class ActionArgs {

    private ActionArgs() {
    }

    // Argument parsing

    // key:value parsing
    public static Map<String, String> parse(String raw) {
        Map<String, String> args = new LinkedHashMap<>();

        if (raw == null || raw.isBlank()) {
            return args;
        }

        for (String token : split(raw.trim())) {
            int sep = token.indexOf(':');

            if (sep > 0) {
                args.put(token.substring(0, sep), unquote(token.substring(sep + 1)));
            }
        }

        return args;
    }

    // Tokenizing 'key:value key:value ...' strings
    public static List<String> split(String args) {
        List<String> tokens = new ArrayList<>();
        int i = 0;
        int n = args.length();

        while (i < n) {
            while (i < n && Character.isWhitespace(args.charAt(i))) {
                i++;
            }

            if (i >= n) {
                break;
            }

            int start = i;
            boolean sawColon = false;

            while (i < n) {
                char c = args.charAt(i);

                if (Character.isWhitespace(c)) {
                    break;
                }

                if (c == ':' && !sawColon) {
                    sawColon = true;

                    if (i + 1 < n && args.charAt(i + 1) == '\'') {
                        int close = closingQuoteIndex(args, i + 1);
                        i = close < 0 ? n : close + 1;
                        continue;
                    }
                }

                i++;
            }

            tokens.add(args.substring(start, i));
        }

        return tokens;
    }

    public static String unquote(String raw) {
        if (!raw.isEmpty() && raw.charAt(0) == '\'') {
            int close = closingQuoteIndex(raw, 0);

            if (close == raw.length() - 1) {
                return unescape(raw.substring(1, close));
            }
        }

        return raw;
    }

    // Quote handling

    // Shared quote scanning
    public static int closingQuoteIndex(String text,
                                        int openIndex) {
        int i = openIndex + 1;

        while (i < text.length()) {
            if (text.charAt(i) == '\'') {
                if (i + 1 < text.length() && text.charAt(i + 1) == '\'') {
                    i += 2;
                    continue;
                }

                return i;
            }

            i++;
        }

        return -1;
    }

    public static String unescape(String text) {
        return text.replace("''", "'");
    }

    public static String escape(String text) {
        return text.replace("'", "''");
    }

    // Cycle resolution

    // resolves a 'to:' step against an ordered list of keys
    public static @Nullable String resolve(List<String> keys,
                                           @Nullable String current,
                                           String to,
                                           Logger logger,
                                           String context) {
        if (keys.isEmpty()) {
            return null;
        }

        int at = current != null ? Math.max(0, keys.indexOf(current)) : 0;
        Integer index = step(at, keys.size(), to, logger, context);

        return index != null ? keys.get(index) : null;
    }

    // The same for pages, which count from 1
    public static @Nullable Integer resolvePage(int page,
                                                int pages,
                                                String to,
                                                Logger logger,
                                                String context) {
        int count = Math.max(1, pages);
        Integer index = step(Math.clamp(page, 1, count) - 1, count, to, logger, context);

        return index != null ? index + 1 : null;
    }

    // the position 'to' leads to from 'at', among 'count' positions. A number counts from 1
    private static @Nullable Integer step(int at,
                                          int count,
                                          String to,
                                          Logger logger,
                                          String context) {
        return switch (to.trim().toLowerCase(Locale.ROOT)) {
            case "next" -> (at + 1) % count;
            case "previous" -> Math.floorMod(at - 1, count);
            case "first" -> 0;
            case "last" -> count - 1;
            default -> {
                try {
                    yield Math.clamp(Integer.parseInt(to.trim()) - 1, 0, count - 1);
                } catch (NumberFormatException e) {
                    logger.warning("Invalid 'to:" + to + "' in " + context
                            + ", expected next/previous/first/last or a number");
                    yield null;
                }
            }
        };
    }
}