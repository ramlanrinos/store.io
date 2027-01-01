package io.store.auth.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.store.auth.audit.AuditAction;
import io.store.auth.audit.AuditLog;
import io.store.auth.docs.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Read-only view of the audit log. There is deliberately no endpoint that writes, changes or deletes entries. */
@Tag(name = "Admin", description = "ADMIN role only")
@RestController
@RequestMapping("/api/v1/admin/audit")
public class AdminAuditController {

    private final AuditLog audit;

    public AdminAuditController(AuditLog audit) {
        this.audit = audit;
    }

    @Operation(summary = "Read the audit log", description = "Newest first. Optional filters by action and by actor id. "
            + "The page size is capped at 100. Entries are written by the service itself, never through the API.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "A page of audit entries")
    @ApiResponse(responseCode = "400", description = "Invalid filter value", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Caller is not an admin", content = @Content(mediaType = "application/problem+json"))
    @GetMapping
    public PageResponse<AuditEntryResponse> list(@RequestParam(required = false) AuditAction action,
            @RequestParam(required = false) UUID actor,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return PageResponse.from(audit.list(action, actor, page, size), AuditEntryResponse::from);
    }
}
