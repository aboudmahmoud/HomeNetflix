package app.nexus.identity.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.identity.NexusPrincipal;
import app.nexus.identity.NexusPrincipal.CredentialSource;

/**
 * Issues and validates opaque access tokens. Tokens are 256-bit random values; only their SHA-256 hash is stored,
 * so a copy of the database cannot be used to impersonate anyone.
 */
@Service
public class TokenService {

    /** A token expires after this long without use (sliding expiry). */
    static final Duration IDLE_LIFETIME = Duration.ofDays(90);
    /** Avoids a database write on every request: usage is recorded at most this often per token. */
    static final Duration TOUCH_INTERVAL = Duration.ofMinutes(5);
    private static final String PREFIX = "nxs_";

    private final AccessTokenRepository tokens;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    TokenService(AccessTokenRepository tokens, Clock clock) {
        this.tokens = tokens;
        this.clock = clock;
    }

    public record IssuedToken(String rawToken, AccessToken token) {
    }

    @Transactional
    public IssuedToken issue(User user, Device device) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        AccessToken token = tokens.save(new AccessToken(hash(raw), user, device, now, now.plus(IDLE_LIFETIME)));
        return new IssuedToken(raw, token);
    }

    /**
     * Resolves a raw token to a principal if it is valid: not revoked, not expired, user enabled, device not blocked.
     */
    @Transactional
    public Optional<NexusPrincipal> authenticate(String rawToken, CredentialSource source, String remoteIp) {
        if (rawToken == null || !rawToken.startsWith(PREFIX) || rawToken.length() > 128) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return tokens.findByHashWithUserAndDevice(hash(rawToken))
                .filter(token -> token.isUsableAt(now))
                .filter(token -> !token.getUser().isDisabled() && !token.getDevice().isBlocked())
                .map(token -> {
                    if (token.getLastUsedAt() == null || token.getLastUsedAt().plus(TOUCH_INTERVAL).isBefore(now)) {
                        token.touch(now, now.plus(IDLE_LIFETIME));
                        token.getDevice().seen(remoteIp, now);
                    }
                    User user = token.getUser();
                    return new NexusPrincipal(user.getId(), user.getUsername(), user.getDisplayName(), user.getRole(),
                            user.getMaxContentRating(), token.getDevice().getId(), token.getId(), source);
                });
    }

    @Transactional
    public void revoke(long tokenId) {
        tokens.findById(tokenId).ifPresent(token -> token.revoke(clock.instant()));
    }

    @Transactional
    public void revokeAllForUser(long userId) {
        tokens.revokeAllForUser(userId, clock.instant());
    }

    @Transactional
    public void revokeAllForUserExcept(long userId, long keepTokenId) {
        tokens.revokeAllForUserExcept(userId, keepTokenId, clock.instant());
    }

    @Transactional
    public void revokeAllForDevice(long deviceId) {
        tokens.revokeAllForDevice(deviceId, clock.instant());
    }

    static String hash(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
