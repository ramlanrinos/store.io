package io.store.auth.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;

import org.junit.jupiter.api.Test;

import io.store.auth.TestJwtKeys;

/** The service must refuse to start with a missing or broken key, with a message that says what to fix. */
class JwtKeyConfigTest {

    private final KeyPair pair = TestJwtKeys.newKeyPair();

    private JwtKeyConfig config(String privateKey, String publicKey) {
        return new JwtKeyConfig(new JwtProperties(privateKey, publicKey, "store.io-auth", Duration.ofMinutes(15)));
    }

    @Test
    void missingPrivateKeyIsRejected() {
        assertThatThrownBy(() -> config("", TestJwtKeys.publicKeyValue(pair)).jwtPrivateKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PRIVATE_KEY is not set");
    }

    @Test
    void notBase64IsRejected() {
        assertThatThrownBy(() -> config("%%% not base64 %%%", "x").jwtPrivateKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PRIVATE_KEY");
    }

    @Test
    void base64ThatIsNotAKeyIsRejected() {
        String garbage = Base64.getEncoder().encodeToString("hello world".getBytes());
        assertThatThrownBy(() -> config(garbage, garbage).jwtPublicKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PUBLIC_KEY");
    }

    @Test
    void aSwappedKeyIsRejected() {
        // A public key given where the private key belongs must not be accepted.
        assertThatThrownBy(() -> config(TestJwtKeys.publicKeyValue(pair), TestJwtKeys.publicKeyValue(pair))
                .jwtPrivateKey())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aKeyShorterThan2048BitsIsRejected() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        KeyPair weak = generator.generateKeyPair();

        assertThatThrownBy(() -> config(TestJwtKeys.privateKeyValue(weak), TestJwtKeys.publicKeyValue(weak))
                .jwtPrivateKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("2048");
    }
}
