package dev.kirothon.resume.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SignupLimiterTest {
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
    void allowsUpToLimitPerAddressThenBlocksUntilNextHour() {
        MovingClock clock = new MovingClock();
        SignupLimiter limiter = new SignupLimiter(3, clock);
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire("10.0.0.1")).isTrue();
        }
        assertThat(limiter.tryAcquire("10.0.0.1")).isFalse();
        assertThat(limiter.tryAcquire("10.0.0.1")).isFalse();
        // 다른 주소는 따로 센다.
        assertThat(limiter.tryAcquire("10.0.0.2")).isTrue();
        // 다음 정시 구간에서 다시 열린다.
        clock.millis.addAndGet(55 * 60_000L);
        assertThat(limiter.tryAcquire("10.0.0.1")).isTrue();
    }

    @Test
    void nullAddressIsCountedAsOneBucket() {
        SignupLimiter limiter = new SignupLimiter(1, new MovingClock());
        assertThat(limiter.tryAcquire(null)).isTrue();
        assertThat(limiter.tryAcquire(null)).isFalse();
    }

    @Test
    void trackedAddressesAreBounded() {
        SignupLimiter limiter = new SignupLimiter(1, new MovingClock());
        for (int i = 0; i < SignupLimiter.MAX_TRACKED + 10; i++) {
            assertThat(limiter.tryAcquire("a" + i)).isTrue();
        }
    }

    @Test
    void rejectsNonPositiveLimit() {
        assertThatThrownBy(() -> new SignupLimiter(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
