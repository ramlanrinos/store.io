package io.store.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.sun.net.httpserver.HttpExchange;

import tools.jackson.databind.JsonNode;

/**
 * A fake of Catalog's internal stock API with the same contract: reserve all or nothing (idempotent per order),
 * a 409 "Insufficient stock" problem with an "errors" list, and release (idempotent). It keeps real stock numbers,
 * so tests can check that a cancel gives the stock back.
 */
public final class StubCatalog extends StubServer {

    private record Product(String name, BigDecimal price) {
    }

    private final Map<Long, Product> products = new ConcurrentHashMap<>();
    private final Map<Long, Integer> stock = new ConcurrentHashMap<>();
    private final Map<Long, List<long[]>> reservations = new ConcurrentHashMap<>();

    public StubCatalog() {
        super("/api/v1/internal/stock/reservations");
    }

    public StubCatalog product(long id, String name, String price, int stockQuantity) {
        products.put(id, new Product(name, new BigDecimal(price)));
        stock.put(id, stockQuantity);
        return this;
    }

    public void changePrice(long id, String price) {
        products.put(id, new Product(products.get(id).name(), new BigDecimal(price)));
    }

    public int stockOf(long id) {
        return stock.get(id);
    }

    public boolean hasReservation(long orderId) {
        return reservations.containsKey(orderId);
    }

    public int reservationCount() {
        return reservations.size();
    }

    public void reset() {
        products.clear();
        stock.clear();
        reservations.clear();
        failWith(0);
        delay(0);
        resetCounter();
    }

    @Override
    protected synchronized void handle(HttpExchange exchange, String path, String method) throws Exception {
        if (method.equals("POST")) {
            reserve(exchange);
        } else if (method.equals("DELETE")) {
            long orderId = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
            List<long[]> taken = reservations.remove(orderId);
            if (taken != null) {
                taken.forEach(item -> stock.merge(item[0], (int) item[1], Integer::sum));
            }
            reply(exchange, 204, "");
        } else {
            reply(exchange, 405, "{}");
        }
    }

    private void reserve(HttpExchange exchange) throws Exception {
        JsonNode body = JSON.readTree(exchange.getRequestBody());
        long orderId = body.get("orderId").asLong();
        List<long[]> wanted = new ArrayList<>();
        for (JsonNode item : body.get("items")) {
            wanted.add(new long[] {item.get("productId").asLong(), item.get("quantity").asInt()});
        }
        boolean repeat = reservations.containsKey(orderId);
        if (!repeat) {
            List<Map<String, Object>> shortItems = new ArrayList<>();
            for (long[] item : wanted) {
                int available = products.containsKey(item[0]) ? stock.get(item[0]) : 0;
                if (!products.containsKey(item[0])) {
                    shortItems.add(shortItem(item, 0, "NOT_FOUND"));
                } else if (available < item[1]) {
                    shortItems.add(shortItem(item, available, "INSUFFICIENT_STOCK"));
                }
            }
            if (!shortItems.isEmpty()) {
                Map<String, Object> problem = new LinkedHashMap<>();
                problem.put("title", "Insufficient stock");
                problem.put("status", 409);
                problem.put("errors", shortItems);
                reply(exchange, 409, JSON.writeValueAsString(problem));
                return;
            }
            wanted.forEach(item -> stock.merge(item[0], -(int) item[1], Integer::sum));
            reservations.put(orderId, wanted);
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        for (long[] item : reservations.get(orderId)) {
            Product product = products.get(item[0]);
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("productId", item[0]);
            line.put("name", product.name());
            line.put("unitPrice", product.price());
            line.put("quantity", item[1]);
            lines.add(line);
        }
        reply(exchange, repeat ? 200 : 201, JSON.writeValueAsString(Map.of("orderId", orderId, "items", lines)));
    }

    private static Map<String, Object> shortItem(long[] item, int available, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("productId", item[0]);
        m.put("requested", item[1]);
        m.put("available", available);
        m.put("reason", reason);
        return m;
    }
}
