package io.store.auth.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import io.store.auth.docs.OpenApiConfig;

/** Any signed-in user (CUSTOMER or ADMIN). Protected by the "authenticated" rule in SecurityConfig. */
@Tag(name = "Account", description = "Endpoints for any signed-in user")
@RestController
@RequestMapping("/api/v1/auth")
public class MeController {

    @Operation(summary = "Who am I", description = "Id and role read from the verified access token.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "The signed-in user")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal Jwt jwt) {
        return new MeResponse(jwt.getSubject(), jwt.getClaimAsString("role"));
    }
}
