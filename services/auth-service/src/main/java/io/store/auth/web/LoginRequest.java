package io.store.auth.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(@Schema(example = "customer@example.com") @NotBlank String email,
        @Schema(example = "choose-a-password-1") @NotBlank @Size(max = 72) String password) {
}
