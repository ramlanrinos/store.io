package io.store.cart.web;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import io.store.cart.cart.CartService;
import io.store.cart.docs.OpenApiConfig;

/**
 * Cart access for the Order service (ADR-0008). Not for browsers or customers: it needs the shared X-Internal-Key
 * header, and Nginx and the BFF never forward these paths.
 */
@Tag(name = "Internal", description = "Service-to-service only: needs the X-Internal-Key header")
@SecurityRequirement(name = OpenApiConfig.INTERNAL_KEY)
@RestController
@RequestMapping("/api/v1/internal/carts")
public class InternalCartController {

    private final CartService cart;

    public InternalCartController(CartService cart) {
        this.cart = cart;
    }

    @Operation(summary = "Read a customer's cart items",
            description = "Product ids and quantities only, no prices. An empty cart gives an empty list.")
    @ApiResponse(responseCode = "200", description = "The items")
    @ApiResponse(responseCode = "401", description = "Missing or wrong internal key", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{customerId}")
    public InternalCartResponse items(@PathVariable UUID customerId) {
        return InternalCartResponse.from(customerId, cart.itemsOf(customerId));
    }

    @Operation(summary = "Empty a customer's cart", description = "Used by Order after a confirmed checkout. Safe to repeat.")
    @ApiResponse(responseCode = "204", description = "Emptied (or already empty)")
    @ApiResponse(responseCode = "401", description = "Missing or wrong internal key", content = @Content(mediaType = "application/problem+json"))
    @DeleteMapping("/{customerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@PathVariable UUID customerId) {
        cart.clear(customerId);
    }
}
