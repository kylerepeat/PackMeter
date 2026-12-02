package com.packmeter.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record FreezeRequest(
        @NotBlank String requestId,
        @NotNull Long accountId,
        @NotNull @PositiveOrZero Long estimatedQty,
        /** Optional custom freeze expiry (epoch seconds). Defaults to now + configured TTL. */
        Long expireAtEpochSecond
) {
}
