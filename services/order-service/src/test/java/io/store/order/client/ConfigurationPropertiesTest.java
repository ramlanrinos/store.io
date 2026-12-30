package io.store.order.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import io.store.order.order.OrderTimeoutProperties;
import io.store.order.security.InternalProperties;

/** The service refuses to start with a missing or weak secret or without the addresses of Cart and Catalog. */
class ConfigurationPropertiesTest {

    @Test
    void cartUrlIsRequired() {
        assertThatThrownBy(() -> new CartProperties(null, null, null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CartProperties("  ", null, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void catalogUrlIsRequired() {
        assertThatThrownBy(() -> new CatalogProperties(null, null, null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CatalogProperties("", null, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void timeoutsHaveShortDefaults() {
        CartProperties cart = new CartProperties("http://cart-service:8080", null, null);
        CatalogProperties catalog = new CatalogProperties("http://catalog-service:8080", null, null);

        assertThat(cart.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(cart.readTimeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(catalog.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(catalog.readTimeout()).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void theInternalKeyMustBeSetAndStrongEnough() {
        assertThatThrownBy(() -> new InternalProperties(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new InternalProperties("change-me")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 16");
        assertThat(new InternalProperties("0123456789abcdef").apiKey()).hasSize(16);
    }

    @Test
    void paymentNeedsAnUrlAndAStrongWebhookSecret() {
        String secret = "0123456789abcdef";
        assertThatThrownBy(() -> new PaymentProperties(null, null, null, secret, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PAYMENT_URL");
        assertThatThrownBy(() -> new PaymentProperties("http://payment:8080", null, null, null, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PAYMENT_WEBHOOK_SECRET");
        assertThatThrownBy(() -> new PaymentProperties("http://payment:8080", null, null, "change-me", null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("at least 16");
    }

    @Test
    void paymentDefaultsAreShortTimeoutsAndThreeAttempts() {
        PaymentProperties payment = new PaymentProperties("http://payment:8080", null, null, "0123456789abcdef", null);

        assertThat(payment.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(payment.readTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(payment.maxAttempts()).isEqualTo(3);
        assertThatThrownBy(() -> new PaymentProperties("http://payment:8080", null, null, "0123456789abcdef", 0))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("at least 1");
    }

    @Test
    void theTimeoutDefaultsToFifteenMinutesAndTheJobRunsEveryThirtySeconds() {
        OrderTimeoutProperties timeout = new OrderTimeoutProperties(null, null, null);

        assertThat(timeout.minutes()).isEqualTo(15);
        assertThat(timeout.pollSeconds()).isEqualTo(30);
        assertThat(timeout.schedulerEnabled()).isTrue();
        assertThatThrownBy(() -> new OrderTimeoutProperties(0, null, null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PAYMENT_TIMEOUT_MINUTES");
        assertThatThrownBy(() -> new OrderTimeoutProperties(null, 0, null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ORDER_TIMEOUT_POLL_SECONDS");
    }
}
