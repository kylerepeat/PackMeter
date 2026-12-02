package com.packmeter.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.OffsetDateTime;

public record CreatePackageRequest(
        @NotNull Long accountId,
        @NotBlank String packageType,
        @NotNull @PositiveOrZero Long totalBalance,
        /** Only for POSTPAID: credit limit. Defaults to totalBalance when omitted. */
        Long creditLimit,
        /** Optional epoch second. Null means never expires. */
        Long expireAtEpochSecond
) {
}
