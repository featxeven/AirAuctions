package com.ftxeven.airauctions.service;

import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Supplier;

// what a check or an operation came to. A check is an Outcome<Void>, an operation carries what it produced
public sealed interface Outcome<T> {

    record Ok<T>(@Nullable T value) implements Outcome<T> {}

    record Denied<T>(Denial denial) implements Outcome<T> {

        // the same refusal, for an outcome of another type
        public <R> Outcome<R> as() {
            return new Denied<>(denial);
        }
    }

    static Outcome<Void> success() {
        return new Ok<>(null);
    }

    static <T> Outcome<T> success(T value) {
        return new Ok<>(value);
    }

    static <T> Outcome<T> denied(Denial denial) {
        return new Denied<>(denial);
    }

    static <T> Outcome<T> denied(String langKey) {
        return denied(new Denial(langKey));
    }

    static <T> Outcome<T> denied(String langKey,
                                 Map<String, String> placeholders) {
        return denied(new Denial(langKey, placeholders));
    }

    default boolean ok() {
        return this instanceof Ok<T>;
    }

    // runs 'next' only when this passed, so a chain of checks stops at the first refusal
    default <R> Outcome<R> then(Supplier<Outcome<R>> next) {
        return this instanceof Denied<T> denied ? denied.as() : next.get();
    }
}