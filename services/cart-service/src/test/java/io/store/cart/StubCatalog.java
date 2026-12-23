package io.store.cart;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A tiny fake of Catalog's public product API, built on the JDK's own HttpServer (no extra test library).
 * Products you {@link #put} are "active"; any other id answers 404 / is missing from the list, exactly like
 * Catalog does for unknown and inactive products. It can also answer 500 or answer slowly, to test timeouts.
 */
public final class StubCatalog {

    private record StubProduct(long id, String name, String price, int stock) {
    }

    private final Map<Long, StubProduct> products = new ConcurrentHashMap<>();
    private final HttpServer server;
    private volatile int failWith;
    private volatile long delayMillis;

    private StubCatalog(HttpServer server) {
        this.server = server;
    }

    public static StubCatalog start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            StubCatalog stub = new StubCatalog(server);
            server.createContext("/api/v1/products", stub::handle);
            server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
            server.start();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public StubCatalog put(long id, String name, String price, int stock) {
        products.put(id, new StubProduct(id, name, new BigDecimal(price).toPlainString(), stock));
        return this;
    }

    public void remove(long id) {
        products.remove(id);
    }

    /** Answer every request with this status (0 = back to normal). */
    public void failWith(int status) {
        this.failWith = status;
    }

    /** Wait this long before answering (0 = answer at once). */
    public void delay(long millis) {
        this.delayMillis = millis;
    }

    /** Stops the server, like Catalog being down. */
    public void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
            if (failWith != 0) {
                reply(exchange, failWith, "{\"title\":\"boom\"}");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getQuery();
            if (path.equals("/api/v1/products")) {
                reply(exchange, 200, list(query));
            } else {
                String idText = path.substring("/api/v1/products/".length());
                StubProduct product = products.get(Long.parseLong(idText));
                if (product == null) {
                    reply(exchange, 404, "{\"title\":\"Product not found\"}");
                } else {
                    reply(exchange, 200, json(product));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            reply(exchange, 400, "{\"title\":\"bad request\"}");
        }
    }

    private String list(String query) {
        List<String> found = new ArrayList<>();
        for (String pair : query == null ? new String[0] : query.split("&")) {
            if (pair.startsWith("ids=")) {
                Stream.of(pair.substring(4).split(",")).filter(s -> !s.isBlank()).map(Long::parseLong)
                        .map(products::get).filter(p -> p != null).forEach(p -> found.add(json(p)));
            }
        }
        return "{\"content\":[" + String.join(",", found) + "],\"page\":0,\"size\":50,\"totalElements\":"
                + found.size() + ",\"totalPages\":1}";
    }

    private static String json(StubProduct p) {
        return "{\"id\":" + p.id() + ",\"categoryId\":1,\"categoryName\":\"Test\",\"name\":\"" + p.name()
                + "\",\"description\":\"d\",\"price\":" + p.price() + ",\"stockQuantity\":" + p.stock()
                + ",\"imageUrl\":null}";
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
