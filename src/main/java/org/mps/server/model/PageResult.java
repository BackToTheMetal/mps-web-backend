package org.mps.server.model;

import java.util.List;

public record PageResult<T>(
        List<T> items,
        int offset,
        int limit,
        boolean more) {
    public static <T> PageResult<T> slice(List<T> all, int offset, int limit) {
        if (offset >= all.size()) {
            return new PageResult<>(List.of(), offset, limit, false);
        }
        final int end = Math.min(all.size(), offset + limit);
        return new PageResult<>(List.copyOf(all.subList(offset, end)), offset, limit, all.size() > end);
    }

    public static <T> PageResult<T> fromFetchedPlusOne(List<T> fetched, int offset, int limit) {
        return new PageResult<>(List.copyOf(fetched.subList(0, Math.min(fetched.size(), limit))), offset, limit, fetched.size() > limit);
    }
}
