package dev.kirothon.resume.user;

import dev.kirothon.resume.security.TokenHasher;
import dev.kirothon.resume.web.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 복구 코드로 새 토큰 발급(요구사항 14). 토큰 해시 교체(=이전 토큰 무효화)와 실패 횟수 갱신을 한 트랜잭션에서 한다.
 * 실패 횟수는 복구 전용 세션 쿠키 기준이다. 쿠키를 지우면 횟수도 새로 시작하므로 무차별 대입을 막는 것은
 * 복구 코드의 길이(100비트)이고, 이 제한은 같은 브라우저에서의 반복 시도를 늦추는 용도다.
 */
@Service
public class RecoveryService {
    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(10);
    static final Duration ATTEMPT_TTL = Duration.ofDays(1);
    static final long MAX_ATTEMPT_ROWS = 10_000;

    public record Recovered(String token, String nickname) {
    }

    private final AnonUserRepository users;
    private final RecoveryAttemptRepository attempts;
    private final TransactionTemplate tx;
    private Clock clock = Clock.systemUTC();

    @Autowired
    public RecoveryService(AnonUserRepository users, RecoveryAttemptRepository attempts,
                           PlatformTransactionManager txManager) {
        this.users = users;
        this.attempts = attempts;
        this.tx = new TransactionTemplate(txManager);
    }

    /** 테스트에서 시간을 옮길 때만 쓴다. */
    void setClock(Clock clock) {
        this.clock = clock;
    }

    public Recovered recover(String sessionId, String rawCode) {
        String sessionHash = TokenHasher.sha256Hex(sessionId);
        String code = TokenHasher.normalizeRecoveryCode(rawCode);
        // 실패 기록은 커밋되어야 하므로 예외는 트랜잭션 밖에서 던진다.
        Object outcome;
        try {
            outcome = tx.execute(status -> attempt(sessionHash, code));
        } catch (DataIntegrityViolationException e) {
            // 같은 세션의 첫 시도 둘이 동시에 행을 만들었다. 한 번 더 하면 잠금 조회로 직렬화된다.
            outcome = tx.execute(status -> attempt(sessionHash, code));
        }
        if (outcome instanceof ApiException e) {
            throw e;
        }
        return (Recovered) outcome;
    }

    private Object attempt(String sessionHash, String code) {
        Instant now = clock.instant();
        RecoveryAttempt a = attempts.findForUpdate(sessionHash).orElse(null);
        if (a != null && a.isLocked(now)) {
            return rateLimited();
        }
        Optional<AnonUser> user = code == null ? Optional.empty()
                : users.findByRecoveryHashForUpdate(TokenHasher.sha256Hex(code));
        if (user.isEmpty()) {
            // 쿠키 없이 반복하는 요청이 표를 끝없이 키우지 못하게, 표가 가득 차면 새 세션의 실패는 기록하지 않는다.
            if (a == null && attempts.count() < MAX_ATTEMPT_ROWS) {
                a = new RecoveryAttempt(sessionHash);
            }
            if (a != null) {
                a.recordFailure(now, MAX_FAILURES, LOCK);
                attempts.saveAndFlush(a);
            }
            return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_RECOVERY_CODE", "복구 코드가 올바르지 않습니다.");
        }
        String token = TokenHasher.newToken();
        AnonUser u = user.get();
        u.replaceToken(TokenHasher.sha256Hex(token));
        users.save(u);
        if (a != null) {
            attempts.delete(a);
        }
        return new Recovered(token, u.getNickname());
    }

    private static ApiException rateLimited() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RECOVERY_RATE_LIMITED",
                "복구 코드를 여러 번 틀렸습니다. 10분 뒤 다시 시도하세요.");
    }

    /** 하루 넘게 쓰이지 않은 실패 기록을 지운다. */
    @Scheduled(fixedDelay = 3_600_000L, initialDelay = 600_000L)
    void purge() {
        attempts.deleteOlderThan(clock.instant().minus(ATTEMPT_TTL));
    }
}
