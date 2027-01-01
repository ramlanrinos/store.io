package io.store.auth.token;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import io.store.auth.user.User;
import io.store.auth.user.UserRepository;

/**
 * Opaque, single-use refresh tokens (ADR-0005). The client holds a random string; the database holds only its
 * SHA-256 hash. Every refresh rotates the token. Presenting an already used token revokes all of that user's tokens.
 */
@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository repository;
    private final UserRepository users;
    private final TokenService tokenService;
    private final Clock clock;
    private final Duration ttl;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository repository, UserRepository users, TokenService tokenService,
            Clock clock, @Value("${jwt.refresh-token-ttl:P7D}") Duration ttl) {
        this.repository = repository;
        this.users = users;
        this.tokenService = tokenService;
        this.clock = clock;
        this.ttl = ttl;
    }

    /** Issues an access token and a new refresh token for a user who has just authenticated. */
    @Transactional
    public IssuedTokens issueFor(User user) {
        return new IssuedTokens(tokenService.issueAccessToken(user), createRefreshToken(user));
    }

    /**
     * Swaps a valid refresh token for a new access token and a new refresh token. The old one stops working.
     * noRollbackFor: the "revoke everything" reaction to token reuse must be saved even though we answer 401.
     */
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public IssuedTokens rotate(String rawToken) {
        Instant now = Instant.now(clock);
        RefreshToken stored = repository.findByTokenHash(hash(rawToken))
                .orElseThrow(InvalidRefreshTokenException::new);

        if (stored.isRevoked()) {
            repository.revokeAllForUser(stored.getUserId(), now);
            throw new InvalidRefreshTokenException();
        }
        if (stored.isExpiredAt(now)) {
            throw new InvalidRefreshTokenException();
        }
        // Atomic "revoke if still active": of two parallel requests with the same token, only one gets 1 here.
        if (repository.revoke(stored.getId(), now) == 0) {
            repository.revokeAllForUser(stored.getUserId(), now);
            throw new InvalidRefreshTokenException();
        }
        User user = users.findById(stored.getUserId()).orElseThrow(InvalidRefreshTokenException::new);
        if (user.isLocked()) {
            throw new InvalidRefreshTokenException();
        }
        return issueFor(user);
    }

    /** Revokes the token. Unknown or already revoked tokens are ignored, so logout is safe to repeat. */
    @Transactional
    public void revoke(String rawToken) {
        repository.findByTokenHash(hash(rawToken))
                .ifPresent(t -> repository.revoke(t.getId(), Instant.now(clock)));
    }

    private String createRefreshToken(User user) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = Instant.now(clock);
        repository.save(new RefreshToken(user.getId(), hash(raw), now, now.plus(ttl)));
        return raw;
    }

    static String hash(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
