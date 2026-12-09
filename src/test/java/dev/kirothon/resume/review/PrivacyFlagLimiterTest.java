package dev.kirothon.resume.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PrivacyFlagLimiterTest {
    static class MovingClock extends Clock {
        final AtomicLong millis = new AtomicLong(Instant.parse("2026-12-09T10:05:00Z").toEpochMilli());

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }

        @Override
        public long millis() {
            return millis.get();
        }
    }

    @Test
    void allowsUpToLimitPerUserThenBlocksUntilTheNextHour() {
        MovingClock clock = new MovingClock();
        PrivacyFlagLimiter limiter = new PrivacyFlagLimiter(2, clock);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThat(limiter.tryAcquire(a)).isTrue();
        assertThat(limiter.tryAcquire(a)).isTrue();
        assertThat(limiter.tryAcquire(a)).isFalse();
        // 다른 사용자는 따로 센다.
        assertThat(limiter.tryAcquire(b)).isTrue();
        // 같은 구간 안에서는 계속 막히고, 정시가 지나면 다시 열린다.
        clock.millis.addAndGet(54 * 60_000L);
        assertThat(limiter.tryAcquire(a)).isFalse();
        clock.millis.addAndGet(60_000L);
        assertThat(limiter.tryAcquire(a)).isTrue();
    }

    @Test
    void trackedUsersAreBounded() {
        PrivacyFlagLimiter limiter = new PrivacyFlagLimiter(1, new MovingClock());
        for (int i = 0; i < PrivacyFlagLimiter.MAX_TRACKED + 10; i++) {
            assertThat(limiter.tryAcquire(UUID.randomUUID())).isTrue();
        }
    }

    @Test
    void rejectsNonPositiveLimit() {
        assertThatThrownBy(() -> new PrivacyFlagLimiter(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
