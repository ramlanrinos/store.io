package io.store.auth.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Registration input. There is deliberately no role field: a role sent by the client is ignored.
 * The password is limited to printable ASCII, 8 to 72 characters, because BCrypt reads at most 72 bytes.
 */
public record RegisterRequest(
        @Schema(example = "customer@example.com") @NotBlank @Email @Size(max = 255) String email,
        @Schema(example = "choose-a-password-1", description = "8-72 printable ASCII characters, at least one letter and one digit")
        @NotBlank
        @Size(min = 8, max = 72, message = "must be between 8 and 72 characters")
        @Pattern(regexp = "[\\x20-\\x7E]*", message = "may only contain printable ASCII characters")
        @Pattern(regexp = "(?=.*[A-Za-z])(?=.*\\d).*", message = "must contain at least one letter and one digit")
        String password) {
}
