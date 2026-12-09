package io.store.auth;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import org.springframework.test.context.DynamicPropertyRegistry;

/** Throwaway RSA key pair generated in memory for tests. Nothing is written to disk or committed. */
public final class TestJwtKeys {

    private TestJwtKeys() {
    }

    public static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The format the service expects: base64 of the PEM text (PKCS#8 private, X.509 public). */
    public static String privateKeyValue(KeyPair pair) {
        return pemAsBase64("PRIVATE KEY", pair.getPrivate().getEncoded());
    }

    public static String publicKeyValue(KeyPair pair) {
        return pemAsBase64("PUBLIC KEY", pair.getPublic().getEncoded());
    }

    private static String pemAsBase64(String label, byte[] der) {
        String pem = "-----BEGIN " + label + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8)).encodeToString(der)
                + "\n-----END " + label + "-----\n";
        return Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.UTF_8));
    }

    /** Call from a {@code @DynamicPropertySource} method of a Spring Boot test. */
    public static void register(DynamicPropertyRegistry registry) {
        KeyPair pair = newKeyPair();
        registry.add("jwt.private-key", () -> privateKeyValue(pair));
        registry.add("jwt.public-key", () -> publicKeyValue(pair));
    }
}
