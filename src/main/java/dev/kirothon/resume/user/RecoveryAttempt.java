package dev.kirothon.resume.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 복구 전용 세션(쿠키)별 연속 실패 횟수와 잠금 시각(요구사항 14.3). 세션 id는 해시로만 저장한다. */
@Entity
@Table(name = "recovery_attempt")
public class RecoveryAttempt {
    @Id
    @Column(name = "session_hash", length = 64, columnDefinition = "char(64)")
    private String sessionHash;

    @Column(name = "failed_count", nullable = false)
    private int failedCount;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RecoveryAttempt() {
    }

    public RecoveryAttempt(String sessionHash) {
        this.sessionHash = sessionHash;
        this.updatedAt = Instant.now();
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    /** 실패를 한 번 더 센다. maxFailures에 닿으면 lockFor 동안 잠그고 횟수를 0으로 되돌린다. */
    public void recordFailure(Instant now, int maxFailures, java.time.Duration lockFor) {
        failedCount++;
        if (failedCount >= maxFailures) {
            lockedUntil = now.plus(lockFor);
            failedCount = 0;
        }
        updatedAt = now;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public int getFailedCount() {
        return failedCount;
    }
}
