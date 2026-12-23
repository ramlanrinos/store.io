package io.store.cart.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import io.store.cart.security.InternalProperties;

/** The service refuses to start with a missing or weak secret or without a Catalog address. */
class ConfigurationPropertiesTest {

    @Test
    void catalogUrlIsRequired() {
        assertThatThrownBy(() -> new CatalogProperties(null, null, null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CatalogProperties("  ", null, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void timeoutsHaveShortDefaults() {
        CatalogProperties properties = new CatalogProperties("http://catalog-service:8080", null, null);

        assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void theInternalKeyMustBeSetAndStrongEnough() {
        assertThatThrownBy(() -> new InternalProperties(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new InternalProperties("")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new InternalProperties("change-me")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 16");
        assertThat(new InternalProperties("0123456789abcdef").apiKey()).hasSize(16);
    }
}
