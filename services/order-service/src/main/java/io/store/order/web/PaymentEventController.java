package io.store.order.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.store.order.order.PaymentEvents;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Payment's webhook (ADR-0009). It needs no token; the signature and timestamp are the proof. The body is taken as
 * raw text so the signature is checked on exactly the bytes Payment signed, and parsed only after it is valid.
 */
@Tag(name = "Payment events", description = "Called by Payment only, signed with the shared webhook secret")
@RestController
@RequestMapping("/api/v1/internal/payment-events")
public class PaymentEventController {

    private final WebhookVerifier verifier;
    private final PaymentEvents events;
    private final JsonMapper json;

    public PaymentEventController(WebhookVerifier verifier, PaymentEvents events, JsonMapper json) {
        this.verifier = verifier;
        this.events = events;
        this.json = json;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Event(String eventId, Long paymentId, Long orderId, String type) {
    }

    @Operation(summary = "Payment outcome (webhook)",
            description = "Payment tells Order that a payment succeeded. Headers X-Webhook-Timestamp (seconds) and "
                    + "X-Webhook-Signature (hex HMAC-SHA256 of timestamp + \".\" + body). The same event id twice "
                    + "changes the order once and is answered 200 both times.")
    @ApiResponse(responseCode = "200", description = "Applied, or already applied before")
    @ApiResponse(responseCode = "400", description = "The signed body is not a valid event", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "401", description = "Wrong signature or a timestamp older than five minutes", content = @Content(mediaType = "application/problem+json"))
    @ApiResponse(responseCode = "503", description = "Payment could not be reached to refund a late payment; Payment retries", content = @Content(mediaType = "application/problem+json"))
    @PostMapping
    public ResponseEntity<?> receive(
            @RequestHeader(name = "X-Webhook-Timestamp", required = false) String timestamp,
            @RequestHeader(name = "X-Webhook-Signature", required = false) String signature,
            @RequestBody(required = false) String body) {
        String raw = body == null ? "" : body;
        verifier.verify(timestamp, signature, raw);

        Event event;
        try {
            event = json.readValue(raw, Event.class);
        } catch (JacksonException e) {
            return badRequest();
        }
        if (event == null || event.eventId() == null || event.eventId().isBlank() || event.type() == null
                || event.orderId() == null || event.paymentId() == null) {
            return badRequest();
        }
        events.apply(event.eventId(), event.type(), event.orderId(), event.paymentId());
        return ResponseEntity.ok().build();
    }

    private static ResponseEntity<ProblemDetail> badRequest() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The event is not valid.");
        problem.setTitle("Invalid request");
        return ResponseEntity.badRequest().contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
