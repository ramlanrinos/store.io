package io.store.order.web;

import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.store.order.docs.OpenApiConfig;
import io.store.order.order.OrderAdminService;
import io.store.order.order.OrderPeriod;
import io.store.order.order.OrderSummaryService;
import io.store.order.order.OrderStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;

/** ADMIN-only order management (ADR-0010). The ADMIN guard for /api/v1/admin/** is in SecurityConfig. */
@Tag(name = "Admin orders", description = "ADMIN role only: every order, and fulfilment")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RestController
@RequestMapping("/api/v1/admin/orders")
public class AdminOrderController {

    private final OrderAdminService admin;
    private final OrderSummaryService summary;

    public AdminOrderController(OrderAdminService admin, OrderSummaryService summary) {
        this.admin = admin;
        this.summary = summary;
    }

    @Operation(summary = "List all orders", description = "Newest first. Optional filters by status and by customer id. "
            + "The page size is capped at 100.")
    @ApiResponse(responseCode = "200", description = "A page of orders (page numbers start at 0)")
    @ApiResponse(responseCode = "400", description = "Invalid filter, page or size", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json"))
    @GetMapping
    public PageResponse<AdminOrderSummaryResponse> list(@RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(admin.list(status, customerId, page, size), AdminOrderSummaryResponse::from);
    }

    @Operation(summary = "Dashboard summary", description = "Order counts for every status and revenue in LKR: "
            + "gross (everything paid), refunded, and net (gross minus refunded). PAID, PROCESSING, SHIPPED and DELIVERED "
            + "orders are net revenue, REFUNDED ones are refunded, all other statuses never produced money. "
            + "The period is by order creation date. With no orders everything is zero.")
    @ApiResponse(responseCode = "200", description = "The summary")
    @ApiResponse(responseCode = "400", description = "Unknown period", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/summary")
    public DashboardSummaryResponse summary(@RequestParam(defaultValue = "ALL") OrderPeriod period) {
        return DashboardSummaryResponse.from(summary.summary(period));
    }

    @Operation(summary = "One order", description = "Any order, with its owner and whether a refund is in progress.")
    @ApiResponse(responseCode = "200", description = "The order")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such order", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{id}")
    public AdminOrderResponse get(@PathVariable @Positive long id) {
        return AdminOrderResponse.from(admin.get(id));
    }

    @Operation(summary = "Start processing", description = "PAID to PROCESSING.")
    @ApiResponse(responseCode = "200", description = "The order, now PROCESSING")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such order", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "Not PAID, or a refund is in progress", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/process")
    public AdminOrderResponse process(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return AdminOrderResponse.from(admin.process(CurrentCustomer.id(jwt), id));
    }

    @Operation(summary = "Ship", description = "PROCESSING to SHIPPED. After this the order can no longer be cancelled or refunded.")
    @ApiResponse(responseCode = "200", description = "The order, now SHIPPED")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such order", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "Not PROCESSING, or a refund is in progress", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/ship")
    public AdminOrderResponse ship(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return AdminOrderResponse.from(admin.ship(CurrentCustomer.id(jwt), id));
    }

    @Operation(summary = "Mark delivered", description = "SHIPPED to DELIVERED.")
    @ApiResponse(responseCode = "200", description = "The order, now DELIVERED")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such order", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "Not SHIPPED", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/deliver")
    public AdminOrderResponse deliver(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return AdminOrderResponse.from(admin.deliver(CurrentCustomer.id(jwt), id));
    }

    @Operation(summary = "Refund", description = "PAID or PROCESSING to REFUNDED: Payment refunds first, then the stock goes back. "
            + "Idempotent in effect: a second call is a 409 and refunds nothing. The action is written to the audit log.")
    @ApiResponse(responseCode = "200", description = "The order, now REFUNDED")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such order", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "Not PAID or PROCESSING (for example shipped, delivered or already refunded)", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "503", description = "Payment or Catalog is unavailable; the order stays as it was and the refund can be retried", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/refund")
    public AdminOrderResponse refund(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return AdminOrderResponse.from(admin.refund(CurrentCustomer.id(jwt), id));
    }
}
