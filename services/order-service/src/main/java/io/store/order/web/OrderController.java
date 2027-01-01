package io.store.order.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import io.store.order.docs.OpenApiConfig;
import io.store.order.order.OrderService;

/** The signed-in customer's own orders (ADR-0008). The customer id always comes from the token. */
@Tag(name = "Orders", description = "CUSTOMER only: checkout and the signed-in customer's orders")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    @Operation(summary = "Check out",
            description = "Turns the customer's cart into an order. The items come from the cart; only the delivery "
                    + "address is sent. Stock is reserved all-or-nothing and the prices are Catalog's prices at "
                    + "this moment. The order is PENDING_PAYMENT (nothing is paid yet) and the cart is emptied. "
                    + "Pay it with POST /{id}/pay. The Idempotency-Key header is required: the same key (and the same "
                    + "address) never creates a second order, the first order is returned again.")
    @ApiResponse(responseCode = "201", description = "The order, waiting for payment")
    @ApiResponse(responseCode = "200", description = "A replay: the order that this Idempotency-Key created earlier")
    @ApiResponse(responseCode = "400", description = "Invalid address or Idempotency-Key, or the cart is empty", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not a customer", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "Not enough stock (the problem lists every short product and the order is stored as CANCELLED), or the Idempotency-Key is still in progress or belongs to a failed checkout", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for a different address", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "503", description = "Cart or Catalog could not be reached in time", content = @Content(mediaType = "application/problem+json"))
    @PostMapping
    public ResponseEntity<OrderResponse> checkout(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") @Pattern(regexp = "[A-Za-z0-9_-]{8,64}",
                    message = "must be 8 to 64 characters: letters, digits, - and _") String idempotencyKey,
            @Valid @RequestBody CheckoutRequest request) {
        OrderService.CheckoutResult result = orders.checkout(CurrentCustomer.id(jwt), idempotencyKey,
                request.shipping().toAddress());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(OrderResponse.from(result.order()));
    }

    @Operation(summary = "My orders", description = "The customer's orders, newest first, one page at a time.")
    @ApiResponse(responseCode = "200", description = "A page of orders (page numbers start at 0)")
    @ApiResponse(responseCode = "400", description = "Invalid page or size", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not a customer", content = @Content(mediaType = "application/problem+json"))
    @GetMapping
    public PageResponse<OrderSummaryResponse> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return PageResponse.from(orders.list(CurrentCustomer.id(jwt), page, size), OrderSummaryResponse::from);
    }

    @Operation(summary = "One order", description = "Status, total, delivery address and the lines with the price at checkout.")
    @ApiResponse(responseCode = "200", description = "The order")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not a customer", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such order, or it belongs to someone else", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{id}")
    public OrderResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return OrderResponse.from(orders.get(CurrentCustomer.id(jwt), id));
    }

    @Operation(summary = "Pay an order",
            description = "One payment attempt for the customer's own PENDING_PAYMENT order. The body is only the demo "
                    + "scenario (SUCCESS, DECLINED or DELAYED); there is no card data. The amount is the order's "
                    + "stored total. SUCCESS makes the order PAID. DECLINED keeps it PENDING_PAYMENT (after the "
                    + "allowed number of declines it becomes FAILED and the stock goes back). DELAYED leaves the "
                    + "attempt pending until Payment's webhook arrives.")
    @ApiResponse(responseCode = "200", description = "The order after this attempt")
    @ApiResponse(responseCode = "400", description = "Missing or unknown scenario", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not a customer", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such order, or it belongs to someone else", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "The order is not waiting for payment, or an attempt is already running", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "503", description = "Payment could not be reached; the order is unchanged", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/pay")
    public OrderResponse pay(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
            @Valid @RequestBody PayRequest request) {
        return OrderResponse.from(orders.pay(CurrentCustomer.id(jwt), id, request.scenario()));
    }

    @Operation(summary = "Cancel an order",
            description = "The customer's own order, and only once. PENDING_PAYMENT (no attempt running) becomes CANCELLED. "
                    + "PAID is refunded first and becomes REFUNDED. The reserved stock goes back to Catalog.")
    @ApiResponse(responseCode = "200", description = "The order, now CANCELLED or REFUNDED")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not a customer", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such order, or it belongs to someone else", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "The order cannot be cancelled now (for example already cancelled, failed, or an attempt is running)", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "503", description = "Payment or Catalog could not be reached; a PAID order stays PAID", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/cancel")
    public OrderResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id) {
        return OrderResponse.from(orders.cancel(CurrentCustomer.id(jwt), id));
    }
}
