package com.ftxeven.airauctions.core.util;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ToIntFunction;

public final class WeightedRandom {

    private WeightedRandom() {
    }

    // null for an empty list, an even pick when nothing has weight
    public static <T> @Nullable T pick(List<T> items,
                                       ToIntFunction<? super T> weight) {
        if (items.isEmpty()) {
            return null;
        }

        ThreadLocalRandom random = ThreadLocalRandom.current();
        int[] weights = items.stream().mapToInt(item -> Math.max(0, weight.applyAsInt(item))).toArray();
        long total = Arrays.stream(weights).asLongStream().sum();

        if (total == 0) {
            return items.get(random.nextInt(items.size()));
        }

        long roll = random.nextLong(total);
        int index = 0;

        while (roll >= weights[index]) {
            roll -= weights[index++];
        }

        return items.get(index);
    }
}