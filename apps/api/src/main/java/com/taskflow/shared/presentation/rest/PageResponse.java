package com.taskflow.shared.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.shared.application.PageResult;
import java.util.List;
import java.util.function.Function;

/** 계약 {@code PageMeta} + {@code items} 의 페이지 응답 (D-011). */
@JsonPropertyOrder({"items", "page", "size", "totalElements", "totalPages"})
public record PageResponse<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    public static <S, T> PageResponse<T> of(PageResult<S> result, Function<? super S, ? extends T> mapper) {
        PageResult<T> mapped = result.map(mapper);
        return new PageResponse<>(mapped.items(), mapped.page(), mapped.size(), mapped.totalElements(),
                mapped.totalPages());
    }
}
