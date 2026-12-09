package io.store.auth.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(@NotBlank String email, @NotBlank @Size(max = 72) String password) {
}
