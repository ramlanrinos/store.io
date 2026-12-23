package io.store.order.client;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Builds the RestClient used for service-to-service calls: short timeouts and the shared internal key. */
final class InternalRestClients {

    static final String KEY_HEADER = "X-Internal-Key";

    private InternalRestClients() {
    }

    static RestClient build(String baseUrl, Duration connectTimeout, Duration readTimeout, String internalKey) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        factory.setReadTimeout(readTimeout);
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader(KEY_HEADER, internalKey)
                .build();
    }
}
