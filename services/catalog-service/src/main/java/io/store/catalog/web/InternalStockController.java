package io.store.catalog.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

import io.store.catalog.docs.OpenApiConfig;
import io.store.catalog.stock.Reservation;
import io.store.catalog.stock.StockReservationService;

/**
 * Stock reservation for Order (ADR-0008). Not for browsers and not for customers: it needs the shared
 * X-Internal-Key header, and Nginx and the BFF never forward these paths.
 */
@Tag(name = "Internal", description = "Service-to-service only: needs the X-Internal-Key header")
@RestController
@RequestMapping("/api/v1/internal/stock/reservations")
public class InternalStockController {

    private final StockReservationService stock;

    public InternalStockController(StockReservationService stock) {
        this.stock = stock;
    }

    @Operation(summary = "Reserve stock for an order",
            description = "All or nothing. Repeating the same request for the same order changes nothing (200). "
                    + "Returns each product's name and current price for the order's price snapshot.",
            security = @SecurityRequirement(name = OpenApiConfig.INTERNAL_KEY))
    @ApiResponse(responseCode = "201", description = "Stock reserved")
    @ApiResponse(responseCode = "200", description = "The order had already reserved exactly these items")
    @ApiResponse(responseCode = "400", description = "Invalid request", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Missing or wrong internal key", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "Not enough stock (lists every short item), or the order already has a different reservation",
            content = @Content(mediaType = "application/problem+json"))
    @PostMapping
    public ResponseEntity<ReservationResponse> reserve(@Valid @RequestBody ReserveStockRequest request) {
        Reservation reservation = stock.reserve(request.orderId(), request.toStockItems());
        return ResponseEntity.status(reservation.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ReservationResponse.from(reservation));
    }

    @Operation(summary = "Give an order's reserved stock back",
            description = "Safe to repeat. An unknown or already released order is not an error.",
            security = @SecurityRequirement(name = OpenApiConfig.INTERNAL_KEY))
    @ApiResponse(responseCode = "204", description = "Released (or nothing to release)")
    @ApiResponse(responseCode = "401", description = "Missing or wrong internal key", content = @Content(mediaType = "application/problem+json"))
    @DeleteMapping("/{orderId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void release(@PathVariable @Positive long orderId) {
        stock.release(orderId);
    }
}
