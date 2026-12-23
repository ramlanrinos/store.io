package io.store.order;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;

/** A fake of Cart's internal API: read a customer's items, clear them. */
public final class StubCart extends StubServer {

    private final Map<String, Map<Long, Integer>> carts = new ConcurrentHashMap<>();
    private final List<String> cleared = new CopyOnWriteArrayList<>();
    private volatile int failClearWith;

    public StubCart() {
        super("/api/v1/internal/carts");
    }

    public StubCart put(UUID customer, long productId, int quantity) {
        carts.computeIfAbsent(customer.toString(), k -> new LinkedHashMap<>()).put(productId, quantity);
        return this;
    }

    public boolean isEmpty(UUID customer) {
        Map<Long, Integer> cart = carts.get(customer.toString());
        return cart == null || cart.isEmpty();
    }

    public List<String> cleared() {
        return cleared;
    }

    /** Make only the clear call fail (the read still works). */
    public void failClearWith(int status) {
        this.failClearWith = status;
    }

    public void reset() {
        carts.clear();
        cleared.clear();
        failClearWith = 0;
        failWith(0);
        delay(0);
        resetCounter();
    }

    @Override
    protected void handle(HttpExchange exchange, String path, String method) throws Exception {
        String id = path.substring("/api/v1/internal/carts/".length());
        if (method.equals("GET")) {
            List<Map<String, Object>> items = new ArrayList<>();
            carts.getOrDefault(id, Map.of()).forEach((product, quantity) ->
                    items.add(Map.of("productId", product, "quantity", quantity)));
            reply(exchange, 200, JSON.writeValueAsString(Map.of("customerId", id, "items", items)));
        } else if (method.equals("DELETE")) {
            if (failClearWith != 0) {
                reply(exchange, failClearWith, "{\"title\":\"boom\"}");
                return;
            }
            carts.remove(id);
            cleared.add(id);
            reply(exchange, 204, "");
        } else {
            reply(exchange, 405, "{}");
        }
    }
}
