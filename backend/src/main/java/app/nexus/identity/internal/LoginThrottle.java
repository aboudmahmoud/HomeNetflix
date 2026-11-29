package app.nexus.identity.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.web.ClientAddress;

/**
 * Brute-force protection for password and PIN checks, kept in memory (a restart resets it, which is acceptable on a LAN).
 *
 * <p>Per key (an account, a profile PIN, or a client IP): after {@value #DELAY_AFTER} failures each further attempt must
 * wait 2^(n-{@value #DELAY_AFTER}) seconds since the last failure; at {@value #LOCK_AFTER} failures the key is locked
 * for {@link #LOCK_DURATION}. Failures older than {@link #WINDOW} are forgotten. IP limits are three times looser and do
 * not apply to loopback (the host's own desktop app).
 */
@Component
public class LoginThrottle {

    private static final Logger log = LoggerFactory.getLogger(LoginThrottle.class);

    static final int DELAY_AFTER = 5;
    static final int LOCK_AFTER = 10;
    static final int IP_FACTOR = 3;
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int MAX_TRACKED_KEYS = 10_000;

    private final Clock clock;
    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    private record Attempts(int failures, Instant firstFailure, Instant lastFailure) {
    }

    /** Throws {@link ErrorCode#TOO_MANY_REQUESTS} with {@code Retry-After} if any key is currently throttled. */
    public void check(String subjectKey, String remoteIp) {
        Instant now = clock.instant();
        long wait = Math.max(secondsToWait(subjectKey, 1, now),
                isLoopback(remoteIp) ? 0 : secondsToWait(ipKey(remoteIp), IP_FACTOR, now));
        if (wait > 0) {
            throw new ApiException(ErrorCode.TOO_MANY_REQUESTS,
                    "Too many failed attempts. Try again in " + wait + " seconds.",
                    Map.of("Retry-After", Long.toString(wait)));
        }
    }

    public void recordFailure(String subjectKey, String remoteIp) {
        Instant now = clock.instant();
        increment(subjectKey, now);
        if (!isLoopback(remoteIp)) {
            increment(ipKey(remoteIp), now);
        }
        log.warn("Failed authentication attempt for {} from {}", subjectKey, remoteIp);
        evictIfLarge(now);
    }

    public void recordSuccess(String subjectKey) {
        attempts.remove(subjectKey);
    }

    public static String accountKey(String username) {
        return "account:" + username.toLowerCase(Locale.ROOT);
    }

    public static String pinKey(long userId) {
        return "pin:" + userId;
    }

    private static String ipKey(String ip) {
        return "ip:" + ip;
    }

    private static boolean isLoopback(String ip) {
        return ClientAddress.isLoopback(ip);
    }

    private long secondsToWait(String key, int factor, Instant now) {
        Attempts a = attempts.get(key);
        if (a == null || isExpired(a, now)) {
            return 0;
        }
        Instant until;
        if (a.failures() >= LOCK_AFTER * factor) {
            until = a.lastFailure().plus(LOCK_DURATION);
        } else if (a.failures() >= DELAY_AFTER * factor) {
            int exponent = Math.min(a.failures() - DELAY_AFTER * factor, 10);
            until = a.lastFailure().plusSeconds(1L << exponent);
        } else {
            return 0;
        }
        long millis = Duration.between(now, until).toMillis();
        return millis <= 0 ? 0 : (millis + 999) / 1000;
    }

    private boolean isExpired(Attempts a, Instant now) {
        boolean locked = a.failures() >= LOCK_AFTER && now.isBefore(a.lastFailure().plus(LOCK_DURATION));
        return !locked && now.isAfter(a.firstFailure().plus(WINDOW));
    }

    private void increment(String key, Instant now) {
        attempts.compute(key, (k, a) -> a == null || isExpired(a, now)
                ? new Attempts(1, now, now)
                : new Attempts(a.failures() + 1, a.firstFailure(), now));
    }

    private void evictIfLarge(Instant now) {
        if (attempts.size() > MAX_TRACKED_KEYS) {
            attempts.entrySet().removeIf(entry -> isExpired(entry.getValue(), now));
        }
    }
}
