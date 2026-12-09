package dev.kirothon.resume.review;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ReviewRepository extends JpaRepository<Review, UUID> {
    boolean existsByVersionIdAndReviewerId(UUID versionId, UUID reviewerId);

    boolean existsByReviewerId(UUID reviewerId);

    /** [resumeId, versionNo, 새 평가 수] 주인이 목록을 마지막으로 연 뒤에 온, 숨기지 않은 평가(요구사항 23). */
    @Query("select v.resumeId, v.versionNo, count(rv) from Review rv, ResumeVersion v, Resume r "
            + "where rv.versionId = v.id and v.resumeId = r.id and r.ownerId = :owner and rv.hiddenAt is null "
            + "and (v.reviewsSeenAt is null or rv.createdAt > v.reviewsSeenAt) group by v.resumeId, v.versionNo")
    List<Object[]> newCountsByOwner(@Param("owner") UUID owner);

    long countByReviewerIdAndCreatedAtAfter(UUID reviewerId, java.time.Instant after);

    /** 내가 남긴 평가 최신 50개(요구사항 20). */
    List<Review> findTop50ByReviewerIdOrderByCreatedAtDescIdDesc(UUID reviewerId);

    List<Review> findByVersionIdOrderByCreatedAtAscIdAsc(UUID versionId);

    /** 후보: 게시됨 + 평가 받기를 멈추지 않음 + 내 이력서 아님 + 내가 평가하지 않음. id만 읽는다(6.3). */
    @Query("select v.id from ResumeVersion v, Resume r where v.resumeId = r.id and v.status = 'PUBLISHED' "
            + "and v.pausedAt is null and r.ownerId <> :me and not exists "
            + "(select 1 from Review rv where rv.versionId = v.id and rv.reviewerId = :me) "
            + "order by v.publishedAt asc, v.id asc")
    List<UUID> candidateVersionIds(@Param("me") UUID me);

    /** [versionId, 평가 수] 평가가 없는 버전은 행이 없다. */
    @Query("select rv.versionId, count(rv) from Review rv where rv.versionId in :ids group by rv.versionId")
    List<Object[]> countsByVersions(@Param("ids") List<UUID> ids);

    /** [versionId, ownerId] */
    @Query("select v.id, r.ownerId from ResumeVersion v, Resume r where v.resumeId = r.id and v.id in :ids")
    List<Object[]> ownersByVersions(@Param("ids") List<UUID> ids);

    /** [reviewerId, 남에게 써 준 평가 수] 샘플 평가는 세지 않는다. */
    @Query("select rv.reviewerId, count(rv) from Review rv where rv.reviewerId in :users and rv.sample = false "
            + "group by rv.reviewerId")
    List<Object[]> givenCounts(@Param("users") List<UUID> users);

    @Query("select count(rv) from Review rv where rv.versionId = :versionId and rv.hiddenAt is null")
    long countByVersion(@Param("versionId") UUID versionId);

    @Query("select coalesce(sum(rv.totalScore), 0) from Review rv where rv.versionId = :versionId "
            + "and rv.hiddenAt is null")
    long sumScoreByVersion(@Param("versionId") UUID versionId);

    @Query("select count(rv) from Review rv where rv.hiddenAt is null and rv.versionId in "
            + "(select v.id from ResumeVersion v where v.resumeId = :resumeId)")
    long countByResume(@Param("resumeId") UUID resumeId);

    @Transactional
    @Modifying
    @Query("update Review rv set rv.sample = true where rv.versionId = :versionId and rv.reviewerId = :reviewerId")
    int markSample(@Param("versionId") UUID versionId, @Param("reviewerId") UUID reviewerId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Review rv where rv.versionId in :versionIds")
    int deleteByVersions(@Param("versionIds") List<UUID> versionIds);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Review rv set rv.hiddenAt = :at where rv.id = :id")
    int markHidden(@Param("id") UUID id, @Param("at") java.time.Instant at);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Review rv set rv.thankedAt = :at where rv.id = :id")
    int markThanked(@Param("id") UUID id, @Param("at") java.time.Instant at);

    /** 평균 총점(소수 둘째 자리 HALF_UP). 평가 0개면 null. */
    default BigDecimal averageScore(UUID versionId) {
        long n = countByVersion(versionId);
        if (n == 0) {
            return null;
        }
        return BigDecimal.valueOf(sumScoreByVersion(versionId)).divide(BigDecimal.valueOf(n), 2,
                RoundingMode.HALF_UP);
    }
}
