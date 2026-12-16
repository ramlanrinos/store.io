package io.store.catalog;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * One throwaway RSA key pair, generated in memory when the tests start. Nothing is written to disk or committed.
 * Catalog only knows the public half; the tests keep the private half to sign tokens the way Auth would.
 * The same pair is shared by all test classes so Spring can reuse its cached application contexts.
 */
public final class TestJwtKeys {

    public static final KeyPair PAIR = newKeyPair();

    /** The shared internal key for service-to-service calls (ADR-0008). Fixed here, never used outside the tests. */
    public static final String INTERNAL_KEY = "test-internal-key-0123456789";

    private TestJwtKeys() {
    }

    private static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The format the service expects: base64 of the PEM text (X.509 public key). */
    public static String publicKeyValue(KeyPair pair) {
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                        .encodeToString(pair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
        return Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.UTF_8));
    }

    /** Call from a {@code @DynamicPropertySource} method of a Spring Boot test. */
    public static void register(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key", () -> publicKeyValue(PAIR));
        registry.add("internal.api-key", () -> INTERNAL_KEY);
    }
}
