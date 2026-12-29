package com.ftxeven.airauctions.service;

import java.util.Map;

// why something can't be done: a lang key and the values its message uses
public record Denial(String langKey,
                     Map<String, String> placeholders) {

    public static final Denial UNAVAILABLE = new Denial("errors.item.unavailable");
    public static final Denial INVALID_PRICE = new Denial("errors.economy.invalid-price");
    public static final Denial INVALID_AMOUNT = new Denial("errors.economy.invalid-amount");
    // another plugin cancelled it and says why itself, so nothing is sent
    public static final Denial CANCELLED = new Denial("");

    public Denial {
        placeholders = Map.copyOf(placeholders);
    }

    public Denial(String langKey) {
        this(langKey, Map.of());
    }
}