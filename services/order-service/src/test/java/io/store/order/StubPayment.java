package io.store.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpExchange;

import tools.jackson.databind.JsonNode;

/**
 * A fake of Payment's internal API with the same contract (ADR-0009): create is idempotent per Idempotency-Key
 * (200 for a replay, 422 for the same key with a different request), one live payment per order (409), SUCCESS
 * succeeds at once, DECLINED fails at once, DELAYED stays PENDING until the test calls {@link #complete}. A refund
 * is idempotent and only works on a SUCCEEDED or REFUNDED payment.
 */
public final class StubPayment extends StubServer {

    public record Payment(long id, long orderId, BigDecimal amount, String scenario, String status, String key) {
        Payment withStatus(String newStatus) {
            return new Payment(id, orderId, amount, scenario, newStatus, key);
        }
    }

    private final AtomicLong ids = new AtomicLong(100);
    private final Map<Long, Payment> payments = new ConcurrentHashMap<>();
    private final Map<String, Long> byKey = new ConcurrentHashMap<>();
    private final List<String> keysSeen = new ArrayList<>();
    private volatile int refundCalls;

    public StubPayment() {
        super("/api/v1/internal/payments");
    }

    public synchronized void reset() {
        payments.clear();
        byKey.clear();
        keysSeen.clear();
        refundCalls = 0;
        failWith(0);
        delay(0);
        resetCounter();
    }

    public synchronized List<Payment> all() {
        return new ArrayList<>(payments.values());
    }

    public synchronized Payment byKey(String key) {
        Long id = byKey.get(key);
        return id == null ? null : payments.get(id);
    }

    public synchronized List<String> keysSeen() {
        return new ArrayList<>(keysSeen);
    }

    public int refundCalls() {
        return refundCalls;
    }

    /** A DELAYED payment finishes (what Payment's scheduled job does). */
    public synchronized void complete(long paymentId) {
        payments.computeIfPresent(paymentId, (id, p) -> p.withStatus("SUCCEEDED"));
    }

    @Override
    protected synchronized void handle(HttpExchange exchange, String path, String method) throws Exception {
        String rest = path.substring("/api/v1/internal/payments".length());
        if (method.equals("POST") && rest.isEmpty()) {
            create(exchange);
        } else if (method.equals("POST") && rest.endsWith("/refund")) {
            refund(exchange, Long.parseLong(rest.substring(1, rest.length() - "/refund".length())));
        } else if (method.equals("GET") && rest.length() > 1) {
            Payment payment = payments.get(Long.parseLong(rest.substring(1)));
            if (payment == null) {
                reply(exchange, 404, "{\"title\":\"Payment not found\"}");
            } else {
                reply(exchange, 200, json(payment));
            }
        } else {
            reply(exchange, 405, "{}");
        }
    }

    private void create(HttpExchange exchange) throws Exception {
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        JsonNode body = JSON.readTree(exchange.getRequestBody());
        long orderId = body.get("orderId").asLong();
        BigDecimal amount = new BigDecimal(body.get("amount").asText());
        String scenario = body.get("scenario").asText();
        keysSeen.add(key);

        Long existing = byKey.get(key);
        if (existing != null) {
            Payment p = payments.get(existing);
            boolean same = p.orderId() == orderId && p.amount().compareTo(amount) == 0 && p.scenario().equals(scenario);
            reply(exchange, same ? 200 : 422, same ? json(p) : "{\"title\":\"Idempotency key reused\"}");
            return;
        }
        boolean live = payments.values().stream().anyMatch(
                p -> p.orderId() == orderId && (p.status().equals("PENDING") || p.status().equals("SUCCEEDED")));
        if (live) {
            reply(exchange, 409, "{\"title\":\"Order already paid\"}");
            return;
        }
        String status = switch (scenario) {
            case "SUCCESS" -> "SUCCEEDED";
            case "DECLINED" -> "FAILED";
            default -> "PENDING";
        };
        Payment payment = new Payment(ids.incrementAndGet(), orderId, amount, scenario, status, key);
        payments.put(payment.id(), payment);
        byKey.put(key, payment.id());
        reply(exchange, 201, json(payment));
    }

    private void refund(HttpExchange exchange, long id) throws Exception {
        refundCalls++;
        Payment payment = payments.get(id);
        if (payment == null) {
            reply(exchange, 404, "{\"title\":\"Payment not found\"}");
        } else if (payment.status().equals("SUCCEEDED") || payment.status().equals("REFUNDED")) {
            payments.put(id, payment.withStatus("REFUNDED"));
            reply(exchange, 200, json(payments.get(id)));
        } else {
            reply(exchange, 409, "{\"title\":\"Payment cannot be refunded\"}");
        }
    }

    private static String json(Payment p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id());
        m.put("orderId", p.orderId());
        m.put("amount", p.amount());
        m.put("currency", "LKR");
        m.put("scenario", p.scenario());
        m.put("status", p.status());
        return JSON.writeValueAsString(m);
    }
}
