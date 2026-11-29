package app.nexus.identity.internal;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import app.nexus.common.error.ApiException;

class LoginThrottleTests {

    private static final String LAN_IP = "192.168.1.50";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));
    private final LoginThrottle throttle = new LoginThrottle(clock);

    @Test
    void firstFailuresAreFree() {
        fail("account:a", 4);
        assertThatCode(() -> throttle.check("account:a", LAN_IP)).doesNotThrowAnyException();
    }

    @Test
    void delayGrowsExponentiallyAfterFiveFailures() {
        fail("account:a", 5);
        assertRetryAfter("account:a", 1);
        clock.advance(Duration.ofSeconds(1));
        assertThatCode(() -> throttle.check("account:a", LAN_IP)).doesNotThrowAnyException();

        fail("account:a", 1); // 6th failure → 2 s
        assertRetryAfter("account:a", 2);
        fail("account:a", 1); // 7th → 4 s
        assertRetryAfter("account:a", 4);
    }

    @Test
    void tenFailuresLockForFifteenMinutes() {
        fail("account:a", 10);
        assertRetryAfter("account:a", 15 * 60);
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        assertThatCode(() -> throttle.check("account:a", LAN_IP)).doesNotThrowAnyException();
    }

    @Test
    void successClearsAccountFailures() {
        fail("account:a", 5);
        throttle.recordSuccess("account:a");
        assertThatCode(() -> throttle.check("account:a", LAN_IP)).doesNotThrowAnyException();
    }

    @Test
    void oldFailuresExpireAfterWindow() {
        fail("account:a", 5);
        clock.advance(Duration.ofMinutes(16));
        fail("account:a", 1);
        assertThatCode(() -> throttle.check("account:a", LAN_IP)).doesNotThrowAnyException();
    }

    @Test
    void ipIsThrottledAcrossAccountsButLoopbackIsExempt() {
        for (int i = 0; i < 15; i++) {
            throttle.recordFailure("account:spray-" + i, LAN_IP);
            throttle.recordFailure("account:local-" + i, "127.0.0.1");
        }
        assertThatThrownBy(() -> throttle.check("account:fresh", LAN_IP)).isInstanceOf(ApiException.class);
        assertThatCode(() -> throttle.check("account:fresh", "127.0.0.1")).doesNotThrowAnyException();
        assertThatCode(() -> throttle.check("account:fresh", "192.168.1.51")).doesNotThrowAnyException();
    }

    private void fail(String key, int times) {
        for (int i = 0; i < times; i++) {
            throttle.recordFailure(key, LAN_IP);
        }
    }

    private void assertRetryAfter(String key, long seconds) {
        assertThatThrownBy(() -> throttle.check(key, LAN_IP))
                .isInstanceOfSatisfying(ApiException.class, ex -> org.assertj.core.api.Assertions
                        .assertThat(ex.headers()).containsEntry("Retry-After", Long.toString(seconds)));
    }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
