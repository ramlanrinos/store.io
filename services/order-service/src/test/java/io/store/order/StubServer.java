package io.store.order;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

/**
 * Base of the fake Cart and fake Catalog: a tiny HTTP server on the JDK's own HttpServer (no extra test library).
 * It checks the X-Internal-Key header like the real services do, and can answer with an error status, answer
 * slowly, or be stopped, to test how Order copes with a failing neighbour.
 */
abstract class StubServer {

    protected static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpServer server;
    private volatile int failWith;
    private volatile long delayMillis;
    /** Changes whenever {@link #delay} is called. A slow request that wakes up under a newer value is dropped. */
    private final AtomicInteger delayEpoch = new AtomicInteger();
    private final AtomicInteger requests = new AtomicInteger();

    protected StubServer(String contextPath) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(contextPath, this::dispatch);
            server.setExecutor(Executors.newFixedThreadPool(8));
            server.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Answer every request with this status (0 = back to normal). */
    public void failWith(int status) {
        this.failWith = status;
    }

    /**
     * Wait this long before answering (0 = answer at once). Requests that are still waiting when this is called
     * again (a test's reset does it) are dropped when they wake up: their caller gave up long ago, and answering
     * them late would change the state of the next test (for example a reservation made four seconds too late).
     */
    public void delay(long millis) {
        this.delayMillis = millis;
        delayEpoch.incrementAndGet();
    }

    /** How many requests arrived since the last {@link #resetCounter()}. */
    public int requests() {
        return requests.get();
    }

    public void resetCounter() {
        requests.set(0);
    }

    public void stop() {
        server.stop(0);
    }

    protected abstract void handle(HttpExchange exchange, String path, String method) throws Exception;

    private void dispatch(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        try {
            if (delayMillis > 0) {
                int epoch = delayEpoch.get();
                Thread.sleep(delayMillis);
                if (delayEpoch.get() != epoch) {
                    exchange.close(); // the test moved on: do not act on this request any more
                    return;
                }
            }
            if (failWith != 0) {
                reply(exchange, failWith, "{\"title\":\"boom\"}");
                return;
            }
            if (!TestJwtKeys.INTERNAL_KEY.equals(exchange.getRequestHeaders().getFirst("X-Internal-Key"))) {
                reply(exchange, 401, "{\"title\":\"Unauthorized\"}");
                return;
            }
            handle(exchange, exchange.getRequestURI().getPath(), exchange.getRequestMethod());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            reply(exchange, 400, "{\"title\":\"bad request in the fake\"}");
        }
    }

    protected static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        if (status == 204) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
