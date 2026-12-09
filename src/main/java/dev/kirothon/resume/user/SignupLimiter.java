package dev.kirothon.resume.user;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 익명 계정 발급 상한(요구사항 22). 접속 주소별로 한 시간(정시 기준 구간)에 만들 수 있는 계정 수를 센다.
 * 주소는 메모리에만 두고 저장하지 않는다. 서버를 다시 띄우면 초기화된다.
 */
@Component
public class SignupLimiter {
    /** 기억하는 주소 수 상한. 넘으면 지난 구간 기록을 버리고, 그래도 넘으면 전부 비운다(막지 않는 쪽으로 실패). */
    static final int MAX_TRACKED = 50_000;

    private record Window(long hour, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final int maxPerHour;
    private final Clock clock;

    @Autowired
    public SignupLimiter(@Value("${app.signup.max-per-hour:120}") int maxPerHour) {
        this(maxPerHour, Clock.systemUTC());
    }

    SignupLimiter(int maxPerHour, Clock clock) {
        if (maxPerHour < 1) {
            throw new IllegalArgumentException("app.signup.max-per-hour must be at least 1");
        }
        this.maxPerHour = maxPerHour;
        this.clock = clock;
    }

    /** 이번 발급을 세고, 상한 안이면 true. */
    public boolean tryAcquire(String address) {
        String key = address == null ? "" : address;
        long hour = clock.millis() / 3_600_000L;
        if (windows.size() >= MAX_TRACKED) {
            windows.values().removeIf(w -> w.hour() != hour);
            if (windows.size() >= MAX_TRACKED) {
                windows.clear();
            }
        }
        Window after = windows.merge(key, new Window(hour, 1),
                (old, fresh) -> old.hour() == hour
                        ? new Window(hour, Math.min(old.count() + 1, maxPerHour + 1))
                        : fresh);
        return after.count() <= maxPerHour;
    }
}
