package io.store.auth.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.store.auth.token.RefreshTokenService;
import io.store.auth.user.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "Auth", description = "Public endpoints: create an account and manage tokens")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final UserService userService;
    private final RefreshTokenService refreshTokenService;

    public AuthController(UserService userService, RefreshTokenService refreshTokenService) {
        this.userService = userService;
        this.refreshTokenService = refreshTokenService;
    }

    @Operation(summary = "Register a new customer",
            description = "Always creates a CUSTOMER. A role sent by the client is ignored.")
    @ApiResponse(responseCode = "201", description = "Account created")
    @ApiResponse(responseCode = "400", description = "Invalid email or password", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "Email already registered", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        return UserResponse.from(userService.registerCustomer(request.email(), request.password()));
    }

    @Operation(summary = "Log in",
            description = "Returns a 15-minute access token and a 7-day refresh token. A wrong email and a wrong password give the same 401.")
    @ApiResponse(responseCode = "200", description = "Signed in")
    @ApiResponse(responseCode = "400", description = "Malformed request", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Invalid credentials", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Correct password, but the account is locked", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        var user = userService.authenticate(request.email(), request.password());
        return TokenResponse.from(refreshTokenService.issueFor(user));
    }

    @Operation(summary = "Refresh tokens",
            description = "Exchanges a refresh token for a new pair and revokes the old one. Reusing a revoked token revokes all tokens of that user.")
    @ApiResponse(responseCode = "200", description = "New token pair")
    @ApiResponse(responseCode = "401", description = "Unknown, expired or revoked refresh token", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return TokenResponse.from(refreshTokenService.rotate(request.refreshToken()));
    }

    @Operation(summary = "Log out", description = "Revokes the refresh token. Answers 204 for any token, so it reveals nothing.")
    @ApiResponse(responseCode = "204", description = "Logged out")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody RefreshRequest request) {
        refreshTokenService.revoke(request.refreshToken());
    }
}
