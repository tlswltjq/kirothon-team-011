package dev.kirothon.resume.user;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 접속 주소별 복구 코드 실패 상한(요구사항 14.3 보완). 세션 쿠키 기준 잠금은 쿠키를 지우면 피할 수 있어,
 * 주소 기준으로 한 시간(정시 구간)의 실패 수를 한 번 더 센다. 주소는 메모리에만 두고 저장하지 않는다.
 */
@Component
public class RecoveryAddressLimiter {
    static final int MAX_TRACKED = 50_000;

    private record Window(long hour, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final int maxFailuresPerHour;
    private final Clock clock;

    @Autowired
    public RecoveryAddressLimiter(@Value("${app.recovery.max-failures-per-hour:30}") int maxFailuresPerHour) {
        this(maxFailuresPerHour, Clock.systemUTC());
    }

    RecoveryAddressLimiter(int maxFailuresPerHour, Clock clock) {
        if (maxFailuresPerHour < 1) {
            throw new IllegalArgumentException("app.recovery.max-failures-per-hour must be at least 1");
        }
        this.maxFailuresPerHour = maxFailuresPerHour;
        this.clock = clock;
    }

    private long hour() {
        return clock.millis() / 3_600_000L;
    }

    private static String key(String address) {
        return address == null ? "" : address;
    }

    /** 이 주소가 이번 구간의 실패 상한에 이르렀으면 true. */
    public boolean isBlocked(String address) {
        Window w = windows.get(key(address));
        return w != null && w.hour() == hour() && w.count() >= maxFailuresPerHour;
    }

    public void recordFailure(String address) {
        long hour = hour();
        if (windows.size() >= MAX_TRACKED) {
            windows.values().removeIf(w -> w.hour() != hour);
            if (windows.size() >= MAX_TRACKED) {
                windows.clear();
            }
        }
        windows.merge(key(address), new Window(hour, 1),
                (old, fresh) -> old.hour() == hour
                        ? new Window(hour, Math.min(old.count() + 1, maxFailuresPerHour))
                        : fresh);
    }
}
