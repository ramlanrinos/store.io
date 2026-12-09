package io.store.auth.web;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.store.auth.docs.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * ADMIN-only area: /api/v1/admin/** requires ROLE_ADMIN in SecurityConfig.
 * The ping is a tiny endpoint to prove the guard works. Real admin APIs replace it in later milestones.
 */
@Tag(name = "Admin", description = "ADMIN role only")
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    @Operation(summary = "Admin ping", description = "Proves the ADMIN guard works.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "Caller is an admin")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Caller is not an admin", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/ping")
    public Map<String, String> ping() {
        return Map.of("status", "ok");
    }
}
