package io.store.payment.web;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.store.payment.docs.OpenApiConfig;
import io.store.payment.payment.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

/** A customer's read access to their own payments (ADR-0009). Money only moves through the internal API. */
@Tag(name = "Payments", description = "The signed-in customer's own payments (CUSTOMER token)")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService payments;

    public PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @Operation(summary = "Read one of my payments",
            description = "Someone else's payment gives 404, exactly like an id that does not exist.")
    @ApiResponse(responseCode = "200", description = "The payment")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not a customer", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "Not found (or not yours)", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{id}")
    public PaymentResponse get(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        return PaymentResponse.from(payments.getForCustomer(id, CurrentCustomer.id(jwt)));
    }

    @Operation(summary = "Read the history of one of my payments",
            description = "The charge and, after a refund, the refund, oldest first. Someone else's payment gives "
                    + "404, exactly like an id that does not exist.")
    @ApiResponse(responseCode = "200", description = "The payment's transactions")
    @ApiResponse(responseCode = "401", description = "No valid token", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "403", description = "Not a customer", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "404", description = "Not found (or not yours)", content = @Content(mediaType = "application/problem+json"))
    @GetMapping("/{id}/transactions")
    public List<TransactionResponse> transactions(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        return payments.transactionsForCustomer(id, CurrentCustomer.id(jwt)).stream()
                .map(TransactionResponse::from).toList();
    }
}
