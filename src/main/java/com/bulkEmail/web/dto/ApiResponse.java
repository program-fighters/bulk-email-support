package com.bulkEmail.web.dto;

import com.bulkEmail.common.filters.CorrelationIdFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.slf4j.MDC;

import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(boolean success, String message, T data, Object errors, String correlationId, Instant timestamp) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, null, data, null, MDC.get(CorrelationIdFilter.MDC_KEY), Instant.now());
    }

    public static <T> ApiResponse<T> ok(String message, T data) {
        return new ApiResponse<>(true, message, data, null, MDC.get(CorrelationIdFilter.MDC_KEY), Instant.now());
    }

    public static <T> ApiResponse<T> error(String message, Object errors) {
        return new ApiResponse<>(false, message, null, errors, MDC.get(CorrelationIdFilter.MDC_KEY), Instant.now());
    }
}
