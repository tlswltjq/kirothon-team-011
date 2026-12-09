package dev.kirothon.resume.resume;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ResumeVersionRepository extends JpaRepository<ResumeVersion, UUID> {
    /** 초안 교체·단어 변경·게시가 같은 행 잠금으로 직렬화되도록 쓴다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from ResumeVersion v where v.id = :id")
    Optional<ResumeVersion> findByIdForUpdate(@Param("id") UUID id);

    Optional<ResumeVersion> findByResumeIdAndVersionNo(UUID resumeId, int versionNo);

    Optional<ResumeVersion> findFirstByResumeIdAndStatus(UUID resumeId, String status);

    List<ResumeVersion> findByResumeIdOrderByVersionNoAsc(UUID resumeId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ResumeVersion v set v.reviewsSeenAt = :at where v.id = :id")
    int markReviewsSeen(@Param("id") UUID id, @Param("at") java.time.Instant at);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ResumeVersion v set v.pausedAt = :at where v.id = :id")
    int markPaused(@Param("id") UUID id, @Param("at") java.time.Instant at);

    /** 처음 알림일 때만 기록하고 평가 받기를 멈춘다(요구사항 35). 이미 알림이 있던 버전은 0을 돌려준다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ResumeVersion v set v.privacyFlaggedAt = :at, v.privacyFlagPage = :page,"
            + " v.pausedAt = coalesce(v.pausedAt, :at)"
            + " where v.id = :id and v.privacyFlaggedAt is null and v.status = 'PUBLISHED'")
    int markPrivacyFlag(@Param("id") UUID id, @Param("at") java.time.Instant at, @Param("page") Integer page);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ResumeVersion v set v.privacyAckAt = :at"
            + " where v.id = :id and v.privacyFlaggedAt is not null and v.privacyAckAt is null")
    int ackPrivacyFlag(@Param("id") UUID id, @Param("at") java.time.Instant at);

    /** 주인이 한 번 확인한 버전에 다시 온 알림: 멈추지 않고 안내만 다시 띄운다(요구사항 35.4). */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ResumeVersion v set v.privacyFlaggedAt = :at, v.privacyFlagPage = :page, v.privacyAckAt = null"
            + " where v.id = :id and v.privacyAckAt is not null and v.pausedAt is null and v.status = 'PUBLISHED'")
    int renotifyPrivacyFlag(@Param("id") UUID id, @Param("at") java.time.Instant at, @Param("page") Integer page);
}
