package io.store.payment.webhook;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpServer;

/**
 * A tiny stand-in for the Order service (the real receiver arrives in issue #106). It records every webhook it gets
 * and can be told to answer 500 for the first N tries of an event, or to hang. JDK only, no test library.
 */
public final class FakeReceiver {

    /** One request as Order would see it. */
    public record Received(String path, String body, String timestamp, String signature) {
    }

    private static final Pattern EVENT_ID = Pattern.compile("\"eventId\":\"([^\"]+)\"");

    private final HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final Map<String, AtomicInteger> failuresLeft = new ConcurrentHashMap<>();
    private volatile long hangMillis;

    public FakeReceiver() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        // Many threads, so one hung request does not block the next one.
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(exchange.getRequestURI().getPath(), body,
                    exchange.getRequestHeaders().getFirst("X-Webhook-Timestamp"),
                    exchange.getRequestHeaders().getFirst("X-Webhook-Signature")));
            if (hangMillis > 0) {
                try {
                    Thread.sleep(hangMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            AtomicInteger left = failuresLeft.get(eventIdOf(body));
            int status = left != null && left.getAndDecrement() > 0 ? 500 : 200;
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
    }

    /** Answer 500 to the first {@code times} deliveries of this event. */
    public void failFirst(String eventId, int times) {
        failuresLeft.put(eventId, new AtomicInteger(times));
    }

    /** Wait this long before answering (to test the sender's read timeout). */
    public void hangFor(long millis) {
        this.hangMillis = millis;
    }

    public List<Received> requestsFor(String eventId) {
        return received.stream().filter(r -> eventId.equals(eventIdOf(r.body()))).toList();
    }

    public int totalRequests() {
        return received.size();
    }

    static String eventIdOf(String body) {
        Matcher m = EVENT_ID.matcher(body);
        return m.find() ? m.group(1) : "";
    }
}
