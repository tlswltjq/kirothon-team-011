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
        PrivacyFlagLimiter limiter = new PrivacyFlagLimiter(2, 100, clock);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThat(limiter.tryAcquire(a, "192.0.2.1")).isTrue();
        assertThat(limiter.tryAcquire(a, "192.0.2.1")).isTrue();
        assertThat(limiter.tryAcquire(a, "192.0.2.1")).isFalse();
        // 다른 사용자는 따로 센다.
        assertThat(limiter.tryAcquire(b, "192.0.2.1")).isTrue();
        // 같은 구간 안에서는 계속 막히고, 정시가 지나면 다시 열린다.
        clock.millis.addAndGet(54 * 60_000L);
        assertThat(limiter.tryAcquire(a, "192.0.2.1")).isFalse();
        clock.millis.addAndGet(60_000L);
        assertThat(limiter.tryAcquire(a, "192.0.2.1")).isTrue();
    }

    @Test
    void manyAccountsFromOneAddressShareTheAddressLimit() {
        PrivacyFlagLimiter limiter = new PrivacyFlagLimiter(3, 2, new MovingClock());
        assertThat(limiter.tryAcquire(UUID.randomUUID(), "2001:db8:1:2::1")).isTrue();
        assertThat(limiter.tryAcquire(UUID.randomUUID(), "2001:db8:1:2::2")).isTrue();
        // 같은 /64의 세 번째 계정은 막히고, 막힌 시도는 그 계정의 횟수를 쓰지 않는다.
        UUID third = UUID.randomUUID();
        assertThat(limiter.tryAcquire(third, "2001:db8:1:2::3")).isFalse();
        assertThat(limiter.tryAcquire(third, "198.51.100.7")).isTrue();
    }

    @Test
    void whenFullInTheCurrentHourItRefusesInsteadOfForgettingLimits() {
        MovingClock clock = new MovingClock();
        PrivacyFlagLimiter limiter = new PrivacyFlagLimiter(1, 1, clock);
        UUID first = UUID.randomUUID();
        assertThat(limiter.tryAcquire(first, "10.0.0.0")).isTrue();
        int i = 1;
        while (limiter.tryAcquire(UUID.randomUUID(), "10.1." + (i / 256) + "." + (i % 256) + ":" + i)) {
            i++;
        }
        assertThat(limiter.tracked()).isLessThanOrEqualTo(PrivacyFlagLimiter.MAX_TRACKED);
        // 가득 찬 뒤에도 먼저 상한에 이른 사용자는 계속 막힌다.
        assertThat(limiter.tryAcquire(first, "10.9.9.9")).isFalse();
        // 다음 구간에는 지난 기록을 치우고 다시 받는다.
        clock.millis.addAndGet(3_600_000L);
        assertThat(limiter.tryAcquire(first, "10.0.0.0")).isTrue();
    }

    @Test
    void rejectsNonPositiveLimit() {
        assertThatThrownBy(() -> new PrivacyFlagLimiter(0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PrivacyFlagLimiter(1, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
