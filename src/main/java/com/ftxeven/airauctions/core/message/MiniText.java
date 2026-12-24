package com.ftxeven.airauctions.core.message;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public final class MiniText {

    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final MiniMessage STRICT = MiniMessage.builder().strict(true).build();

    public static MiniMessage mini() {
        return MINI;
    }

    public static Component parseDynamic(String miniMessageText) {
        return MINI.deserialize(miniMessageText);
    }

    public static Component parse(String miniMessageText,
                                  TagResolver resolver) {
        return MINI.deserialize(miniMessageText, resolver);
    }

    public static String plain(Component component) {
        return component != null
                ? PlainTextComponentSerializer.plainText().serialize(component)
                : "";
    }

    public static String plain(String miniMessageText) {
        return plain(parseDynamic(miniMessageText));
    }

    public static String fragment(Component component) {
        return STRICT.serialize(component);
    }

    public static String balanced(String miniMessageText) {
        try {
            STRICT.deserialize(miniMessageText);
            return miniMessageText;
        } catch (ParsingException e) {
            return fragment(parseDynamic(miniMessageText));
        }
    }
}