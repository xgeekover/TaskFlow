package com.taskflow.shared.application;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * 페이지 조회 결과 (D-011): 0부터 세는 {@code page}, 요청한 {@code size}, 전체 건수. {@code totalPages} 는 계산한다.
 */
public record PageResult<T>(List<T> items, int page, int size, long totalElements) {

    public PageResult {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (page < 0 || size < 1 || totalElements < 0) {
            throw new IllegalArgumentException("page ≥ 0, size ≥ 1, totalElements ≥ 0: " + page + "/" + size + "/"
                    + totalElements);
        }
    }

    public int totalPages() {
        return (int) ((totalElements + size - 1) / size);
    }

    public <R> PageResult<R> map(Function<? super T, ? extends R> mapper) {
        return new PageResult<>(items.stream().<R>map(mapper).toList(), page, size, totalElements);
    }

    /** {@code LIMIT ? OFFSET ?} 의 OFFSET. */
    public static long offset(int page, int size) {
        return (long) page * size;
    }
}
