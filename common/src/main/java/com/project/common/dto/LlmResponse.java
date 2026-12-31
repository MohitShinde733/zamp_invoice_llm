package com.project.common.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmResponse<T> {
    private boolean success;
    private T data;
    private String errorCode;
    private String errorMessage;
    private String provider;

    public static <T> LlmResponse<T> ok(T data, String provider) {
        return LlmResponse.<T>builder().success(true).data(data).provider(provider).build();
    }

    public static <T> LlmResponse<T> error(String code, String message, String provider) {
        return LlmResponse.<T>builder().success(false).errorCode(code).errorMessage(message).provider(provider).build();
    }
}
