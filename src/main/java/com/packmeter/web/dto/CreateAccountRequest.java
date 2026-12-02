package com.packmeter.web.dto;

import jakarta.validation.constraints.NotBlank;

public record CreateAccountRequest(@NotBlank String accountName) {
}
