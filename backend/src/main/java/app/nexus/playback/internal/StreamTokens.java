package app.nexus.playback.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import app.nexus.common.config.NexusProperties;

/**
 * Signs stream URLs (docs/05-security.md §4). Players cannot reliably attach auth headers to every media request
 * (video elements, hls.js segment loads, AVPlayer), so the session id plus an HMAC-signed expiry is embedded in the
 * URL path. Being in the path (not the query) means relative segment URLs inside HLS playlists inherit it.
 * A token only unlocks the one playback session it was issued for.
 */
@Component
class StreamTokens {

    static final Duration LIFETIME = Duration.ofHours(24);

    private final byte[] secret;
    private final Clock clock;

    StreamTokens(NexusProperties properties, Clock clock) {
        this.secret = loadOrCreateSecret(properties.resolvedDataDir().resolve("stream-secret.key"));
        this.clock = clock;
    }

    String issue(String sessionId) {
        long exp = clock.instant().plus(LIFETIME).getEpochSecond();
        return exp + "." + sign(sessionId + "|" + exp);
    }

    boolean verify(String sessionId, String token) {
        int dot = token.indexOf('.');
        if (dot <= 0) {
            return false;
        }
        long exp;
        try {
            exp = Long.parseLong(token.substring(0, dot));
        } catch (NumberFormatException e) {
            return false;
        }
        if (Instant.ofEpochSecond(exp).isBefore(clock.instant())) {
            return false;
        }
        byte[] expected = sign(sessionId + "|" + exp).getBytes(StandardCharsets.US_ASCII);
        byte[] actual = token.substring(dot + 1).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, actual);
    }

    private String sign(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] loadOrCreateSecret(Path file) {
        try {
            if (Files.isRegularFile(file)) {
                byte[] existing = Files.readAllBytes(file);
                if (existing.length >= 32) {
                    return existing;
                }
            }
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            Files.createDirectories(file.getParent());
            Files.write(file, key);
            return key;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read or create the stream signing key " + file, e);
        }
    }
}
