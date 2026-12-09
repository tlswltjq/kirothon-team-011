package dev.kirothon.resume.review;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface AnnotationRepository extends JpaRepository<Annotation, Long> {
    List<Annotation> findByReviewIdInOrderByReviewIdAscSeqAsc(Collection<UUID> reviewIds);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Annotation a set a.resolvedAt = :at where a.reviewId = :reviewId and a.seq = :seq")
    int markResolved(@Param("reviewId") UUID reviewId, @Param("seq") int seq, @Param("at") java.time.Instant at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Annotation a where a.reviewId in "
            + "(select rv.id from Review rv where rv.versionId in :versionIds)")
    int deleteByVersions(@Param("versionIds") Collection<UUID> versionIds);

    /** 버전의 핀 수와 반영된 핀 수(숨긴 평가의 핀은 뺀다): [전체, 반영]. */
    @Query("select count(a), coalesce(sum(case when a.resolvedAt is not null then 1 else 0 end), 0) from Annotation a"
            + " where a.reviewId in (select rv.id from Review rv where rv.versionId = :versionId and rv.hiddenAt is null)")
    List<Object[]> pinCounts(@Param("versionId") UUID versionId);
}
