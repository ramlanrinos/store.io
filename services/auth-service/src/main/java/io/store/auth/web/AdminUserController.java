package io.store.auth.web;

import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.store.auth.admin.UserAdminService;
import io.store.auth.docs.OpenApiConfig;
import io.store.auth.user.AccountStatus;
import io.store.auth.user.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

/** ADMIN-only user management (ADR-0010). The ADMIN guard for /api/v1/admin/** is in SecurityConfig. */
@Tag(name = "Admin", description = "ADMIN role only")
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserController {

    private final UserAdminService admin;

    public AdminUserController(UserAdminService admin) {
        this.admin = admin;
    }

    @Operation(summary = "List users", description = "Newest first. Optional filters by role and status. "
            + "The page size is capped at 100. Password hashes are never returned.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "A page of users")
    @ApiResponse(responseCode = "400", description = "Invalid filter value", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Caller is not an admin", content = @Content(mediaType = "application/problem+json"))
    @GetMapping
    public PageResponse<AdminUserResponse> list(@RequestParam(required = false) Role role,
            @RequestParam(required = false) AccountStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return PageResponse.from(admin.list(role, status, page, size), AdminUserResponse::from);
    }

    @Operation(summary = "Customer summary", description = "Customer counts for the dashboard: total, active, locked and "
            + "registered in the last 7 days. Admins are not counted. An empty table gives zeros.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "The counts")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Caller is not an admin", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/summary")
    public UserAdminService.CustomerSummary summary() {
        return admin.customerSummary();
    }

    @Operation(summary = "Lock an account",
            description = "The user can no longer log in or refresh, and their refresh tokens are revoked. "
                    + "An access token already issued works until it expires (ADR-0010). Repeating it is harmless.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "The account is locked")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Caller is not an admin", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such user", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "Own account or another admin", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/lock")
    public AdminUserResponse lock(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AdminUserResponse.from(admin.lock(UUID.fromString(jwt.getSubject()), id));
    }

    @Operation(summary = "Unlock an account", description = "The user can log in again. Repeating it is harmless.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "The account is active")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Caller is not an admin", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such user", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/unlock")
    public AdminUserResponse unlock(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AdminUserResponse.from(admin.unlock(UUID.fromString(jwt.getSubject()), id));
    }
}
