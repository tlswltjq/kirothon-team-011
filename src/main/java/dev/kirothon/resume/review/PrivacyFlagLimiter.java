package dev.kirothon.resume.review;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 사용자별 개인정보 알림 상한(요구사항 35.5). 알림 한 번이 평가 받기를 멈추므로, 한 사람이 대기열 전체를
 * 멈추지 못하게 한 시간(정시 구간)에 보낼 수 있는 수를 제한한다. 메모리에만 둔다.
 */
@Component
public class PrivacyFlagLimiter {
    static final int MAX_TRACKED = 50_000;

    private record Window(long hour, int count) {
    }

    private final ConcurrentHashMap<UUID, Window> windows = new ConcurrentHashMap<>();
    private final int maxPerHour;
    private final Clock clock;

    @Autowired
    public PrivacyFlagLimiter(@Value("${app.privacy-flag.max-per-hour:3}") int maxPerHour) {
        this(maxPerHour, Clock.systemUTC());
    }

    PrivacyFlagLimiter(int maxPerHour, Clock clock) {
        if (maxPerHour < 1) {
            throw new IllegalArgumentException("app.privacy-flag.max-per-hour must be at least 1");
        }
        this.maxPerHour = maxPerHour;
        this.clock = clock;
    }

    /** 이번 구간에 한 번 더 보낼 수 있으면 세고 true, 상한에 이르렀으면 false. */
    public boolean tryAcquire(UUID userId) {
        long hour = clock.millis() / 3_600_000L;
        if (windows.size() >= MAX_TRACKED) {
            windows.values().removeIf(w -> w.hour() != hour);
            if (windows.size() >= MAX_TRACKED) {
                windows.clear();
            }
        }
        Window after = windows.merge(userId, new Window(hour, 1),
                (old, fresh) -> old.hour() == hour ? new Window(hour, old.count() + 1) : fresh);
        return after.count() <= maxPerHour;
    }
}
