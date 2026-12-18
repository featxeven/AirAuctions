package com.ftxeven.airauctions.database.query;

import java.util.List;

// One page of results plus pagination/header metadata (%current%, %total%, %page%, %pages%)
public record PageResult<T>(List<T> items,
                            int page,
                            int totalPages,
                            long totalResults
) {

    public PageResult {
        items = List.copyOf(items);
    }

    public static <T> PageResult<T> empty(int page) {
        return new PageResult<>(
                List.of(),
                Math.max(1, page),
                1,
                0
        );
    }

    // One page of an already ordered list, the requested page clamped into range
    public static <T> PageResult<T> of(List<T> ordered,
                                       int requestedPage,
                                       int pageSize) {
        long total = ordered.size();

        if (total == 0) {
            return empty(requestedPage);
        }

        int size = Math.max(1, pageSize);
        int totalPages = Math.max(1, (int) Math.ceil(total / (double) size));
        int page = Math.clamp(requestedPage, 1, totalPages);
        int from = (int) Math.min((long) (page - 1) * size, total);
        int to = (int) Math.min(from + (long) size, total);

        return new PageResult<>(
                ordered.subList(from, to),
                page,
                totalPages,
                total
        );
    }
}