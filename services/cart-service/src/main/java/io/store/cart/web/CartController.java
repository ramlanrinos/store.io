package io.store.cart.web;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import io.store.cart.cart.CartService;
import io.store.cart.docs.OpenApiConfig;

/** The signed-in customer's own cart (ADR-0008). The customer id always comes from the token. */
@Tag(name = "Cart", description = "CUSTOMER only: the signed-in customer's cart")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RestController
@RequestMapping("/api/v1/cart")
public class CartController {

    private final CartService cart;

    public CartController(CartService cart) {
        this.cart = cart;
    }

    @Operation(summary = "Show the cart",
            description = "Lines with name, unit price, stock and line total, plus the cart total (LKR). "
                    + "Prices come from Catalog now, not from when the product was added. "
                    + "A product Catalog no longer sells is marked available=false and left out of the total.")
    @ApiResponse(responseCode = "200", description = "The cart (empty lines list for an empty cart)")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not a customer", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "503", description = "Catalog could not be reached in time", content = @Content(mediaType = "application/problem+json"))
    @GetMapping
    public CartResponse show(@AuthenticationPrincipal Jwt jwt) {
        return CartResponse.from(cart.view(CurrentCustomer.id(jwt)));
    }

    @Operation(summary = "Add a product",
            description = "Adds the product, or adds to the quantity already in the cart (never above 10).")
    @ApiResponse(responseCode = "200", description = "The line as stored")
    @ApiResponse(responseCode = "400", description = "Invalid request", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "The product does not exist or is no longer sold", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "The cart already holds 50 different products", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "503", description = "Catalog could not be reached in time", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/items")
    public CartItemResponse add(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AddItemRequest request) {
        return CartItemResponse.from(cart.add(CurrentCustomer.id(jwt), request.productId(), request.quantity()));
    }

    @Operation(summary = "Set the quantity of a product in the cart")
    @ApiResponse(responseCode = "200", description = "The line as stored")
    @ApiResponse(responseCode = "400", description = "Invalid request", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "The product is not in the cart", content = @Content(mediaType = "application/problem+json"))
    @PutMapping("/items/{productId}")
    public CartItemResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long productId,
            @Valid @RequestBody UpdateItemRequest request) {
        return CartItemResponse.from(cart.setQuantity(CurrentCustomer.id(jwt), productId, request.quantity()));
    }

    @Operation(summary = "Remove a product", description = "Removing a product that is not in the cart is not an error.")
    @ApiResponse(responseCode = "204", description = "Removed")
    @DeleteMapping("/items/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long productId) {
        cart.remove(CurrentCustomer.id(jwt), productId);
    }

    @Operation(summary = "Empty the cart")
    @ApiResponse(responseCode = "204", description = "Emptied")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@AuthenticationPrincipal Jwt jwt) {
        cart.clear(CurrentCustomer.id(jwt));
    }
}
