package io.store.payment.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Creates and reads payments (ADR-0009). The idempotency rules live here:
 * the same key and the same request returns the first payment, the same key with a different request is refused,
 * and the database (not application code) decides when two requests arrive at the same moment.
 */
@Service
public class PaymentService {

    private final PaymentRepository payments;
    private final PaymentWriter writer;

    PaymentService(PaymentRepository payments, PaymentWriter writer) {
        this.payments = payments;
        this.writer = writer;
    }

    public PaymentResult create(String idempotencyKey, NewPayment request) {
        String hash = hash(request);
        Optional<Payment> existing = payments.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), hash);
        }
        // An order that already has a pending or successful payment takes no new charge at all, whatever the
        // scenario. (The unique index below is the safety net for requests that arrive at the same moment.)
        if (payments.existsByActiveOrderId(request.orderId())) {
            return replayOrConflict(idempotencyKey, hash, request);
        }
        try {
            return new PaymentResult(writer.insert(idempotencyKey, hash, request), true);
        } catch (DataIntegrityViolationException e) {
            // A unique constraint said no.
            return replayOrConflict(idempotencyKey, hash, request);
        }
    }

    /**
     * The order already has a live payment, or the database refused our insert. Look the key up once more:
     * if it exists now, an identical request won the race a moment ago and this one is a replay (or a 422 if the
     * request differs). Only when the key is still unknown is this a different request for a paid order (409).
     */
    private PaymentResult replayOrConflict(String idempotencyKey, String hash, NewPayment request) {
        return payments.findByIdempotencyKey(idempotencyKey)
                .map(winner -> replay(winner, hash))
                .orElseThrow(() -> new OrderAlreadyPaidException(request.orderId()));
    }

    public Payment get(long id) {
        return payments.findById(id).orElseThrow(PaymentNotFoundException::new);
    }

    /** A customer sees only their own payment. Someone else's id gives the same answer as an unknown id. */
    public Payment getForCustomer(long id, UUID customerId) {
        return payments.findByIdAndCustomerId(id, customerId).orElseThrow(PaymentNotFoundException::new);
    }

    private static PaymentResult replay(Payment first, String hash) {
        if (!first.getRequestHash().equals(hash)) {
            throw new IdempotencyKeyReusedException();
        }
        return new PaymentResult(first, false);
    }

    /** SHA-256 of the fields that make a request "the same request". The amount is normalised to 2 decimals. */
    static String hash(NewPayment request) {
        String canonical = request.orderId() + "|" + request.customerId() + "|"
                + request.amount().setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString() + "|"
                + request.scenario();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
