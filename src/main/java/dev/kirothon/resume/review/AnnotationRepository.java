package dev.kirothon.resume.review;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AnnotationRepository extends JpaRepository<Annotation, Long> {
    List<Annotation> findByReviewIdInOrderByReviewIdAscSeqAsc(Collection<UUID> reviewIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Annotation a where a.reviewId in "
            + "(select rv.id from Review rv where rv.versionId in :versionIds)")
    int deleteByVersions(@Param("versionIds") Collection<UUID> versionIds);
}
