package dev.kirothon.resume.review;

import dev.kirothon.resume.user.AddressKey;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 개인정보 알림 상한(요구사항 35.5). 알림 한 번이 평가 받기를 멈추므로, 한 사람이 대기열 전체를 멈추지 못하게
 * 한 시간(정시 구간)에 보낼 수 있는 수를 사용자별로, 그리고 계정을 여러 개 만드는 경우에 대비해 접속 주소별로도
 * 제한한다. 메모리에만 둔다.
 */
@Component
public class PrivacyFlagLimiter {
    static final int MAX_TRACKED = 50_000;

    private record Window(long hour, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final int maxPerHour;
    private final int maxPerAddressPerHour;
    private final Clock clock;

    @Autowired
    public PrivacyFlagLimiter(@Value("${app.privacy-flag.max-per-hour:3}") int maxPerHour,
                              @Value("${app.privacy-flag.max-per-address-per-hour:10}") int maxPerAddressPerHour) {
        this(maxPerHour, maxPerAddressPerHour, Clock.systemUTC());
    }

    PrivacyFlagLimiter(int maxPerHour, int maxPerAddressPerHour, Clock clock) {
        if (maxPerHour < 1 || maxPerAddressPerHour < 1) {
            throw new IllegalArgumentException("app.privacy-flag limits must be at least 1");
        }
        this.maxPerHour = maxPerHour;
        this.maxPerAddressPerHour = maxPerAddressPerHour;
        this.clock = clock;
    }

    /** 사용자와 주소 둘 다 이번 구간에 여유가 있으면 세고 true. 어느 한쪽이 상한이면 false. */
    public synchronized boolean tryAcquire(UUID userId, String address) {
        long hour = clock.millis() / 3_600_000L;
        String userKey = "u:" + userId;
        String addressKey = "a:" + AddressKey.of(address);
        if (count(userKey, hour) >= maxPerHour || count(addressKey, hour) >= maxPerAddressPerHour) {
            return false;
        }
        if (windows.size() + 2 > MAX_TRACKED) {
            windows.values().removeIf(w -> w.hour() != hour);
            if (windows.size() + 2 > MAX_TRACKED) {
                // 이번 구간 기록만으로 가득 찼으면 기록을 지워 상한을 푸는 대신 새 알림을 받지 않는다.
                return false;
            }
        }
        windows.put(userKey, new Window(hour, count(userKey, hour) + 1));
        windows.put(addressKey, new Window(hour, count(addressKey, hour) + 1));
        return true;
    }

    private int count(String key, long hour) {
        Window w = windows.get(key);
        return w != null && w.hour() == hour ? w.count() : 0;
    }

    int tracked() {
        return windows.size();
    }
}
