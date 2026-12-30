package io.store.payment.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.store.payment.docs.OpenApiConfig;
import io.store.payment.payment.PaymentResult;
import io.store.payment.payment.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Payments for the Order service (ADR-0009). Not for browsers or customers: it needs the shared X-Internal-Key
 * header, and Nginx and the BFF never forward these paths.
 */
@Tag(name = "Internal", description = "Service-to-service only: needs the X-Internal-Key header")
@SecurityRequirement(name = OpenApiConfig.INTERNAL_KEY)
@RestController
@RequestMapping("/api/v1/internal/payments")
public class InternalPaymentController {

    private final PaymentService payments;

    public InternalPaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @Operation(summary = "Create a payment (demo gateway)",
            description = "The outcome depends on the scenario: SUCCESS succeeds, DECLINED fails, DELAYED stays "
                    + "PENDING. The Idempotency-Key makes the call safe to repeat: the same key and request returns "
                    + "the first payment (200), the same key with a different request is refused (422), and an "
                    + "order that already has a pending or successful payment under another key is refused (409).")
    @ApiResponse(responseCode = "201", description = "A new payment was created")
    @ApiResponse(responseCode = "200", description = "The same request was sent before: the first payment")
    @ApiResponse(responseCode = "400", description = "Invalid request", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Missing or wrong internal key", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "The order already has a live payment", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for a different request", content = @Content(mediaType = "application/problem+json"))
    @PostMapping
    public ResponseEntity<PaymentResponse> create(
            @RequestHeader("Idempotency-Key")
            @NotBlank @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9._:-]+", message = "may only contain letters, digits and . _ : -")
            String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request) {
        PaymentResult result = payments.create(idempotencyKey, request.toNewPayment());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(PaymentResponse.from(result.payment()));
    }

    @Operation(summary = "Read a payment", description = "Used by Order to check a payment's status.")
    @ApiResponse(responseCode = "200", description = "The payment")
    @ApiResponse(responseCode = "401", description = "Missing or wrong internal key", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such payment", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{id}")
    public PaymentResponse get(@PathVariable long id) {
        return PaymentResponse.from(payments.get(id));
    }

    @Operation(summary = "Refund a payment",
            description = "Refunds the full amount of a successful payment and records a REFUND transaction. Safe to "
                    + "repeat: an already refunded payment is returned again and nothing new is written, also when "
                    + "two calls arrive at the same moment. A payment that is pending or failed was never paid and "
                    + "is refused (409).")
    @ApiResponse(responseCode = "200", description = "The refunded payment (first call or repeat)")
    @ApiResponse(responseCode = "401", description = "Missing or wrong internal key", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "No such payment", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "409", description = "The payment is pending or failed, so there is nothing to refund", content = @Content(mediaType = "application/problem+json"))
    @PostMapping("/{id}/refund")
    public PaymentResponse refund(@PathVariable long id) {
        return PaymentResponse.from(payments.refund(id));
    }
}
