package com.ftxeven.airauctions.database.cache.sync;

import java.util.function.Consumer;

public interface CacheSync {

    default void publish(String channel,
                         String key) {
    }

    default void subscribe(String channel,
                           Consumer<String> onInvalidated) {
    }

    default void close() {
    }

    // whether other servers change the same database
    default boolean shared() {
        return true;
    }

    static CacheSync disabled() {
        return new CacheSync() {
            @Override
            public boolean shared() {
                return false;
            }
        };
    }
}