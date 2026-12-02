package com.packmeter.web.dto;

import jakarta.validation.constraints.NotBlank;

public record ReleaseRequest(@NotBlank String requestId) {
}
