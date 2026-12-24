package com.ftxeven.airauctions.util;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ToIntFunction;

public final class WeightedRandom {

    private WeightedRandom() {
    }

    // null for an empty list, an even pick when nothing has weight
    public static <T> T pick(List<T> items,
                             ToIntFunction<T> weight) {
        if (items.isEmpty()) {
            return null;
        }

        int total = items.stream().mapToInt(item -> Math.max(0, weight.applyAsInt(item))).sum();

        if (total <= 0) {
            return items.get(ThreadLocalRandom.current().nextInt(items.size()));
        }

        int roll = ThreadLocalRandom.current().nextInt(total);

        for (T item : items) {
            roll -= Math.max(0, weight.applyAsInt(item));

            if (roll < 0) {
                return item;
            }
        }

        return items.getLast();
    }
}