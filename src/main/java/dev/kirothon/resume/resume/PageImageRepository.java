package dev.kirothon.resume.resume;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PageImageRepository extends JpaRepository<PageImage, PageImage.Key> {
    Optional<PageImage> findByVersionIdAndPageNo(UUID versionId, int pageNo);

    List<PageImage> findByVersionIdOrderByPageNoAsc(UUID versionId);

    /** PNG를 읽지 않고 쪽별 픽셀 크기만 가져온다. */
    record PageDims(int pageNo, int widthPx, int heightPx) {
    }

    @Query("select new dev.kirothon.resume.resume.PageImageRepository$PageDims(p.pageNo, p.widthPx, p.heightPx) "
            + "from PageImage p where p.versionId = :versionId order by p.pageNo asc")
    List<PageDims> dimsByVersion(@Param("versionId") UUID versionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PageImage p where p.versionId = :versionId")
    void deleteByVersion(@Param("versionId") UUID versionId);
}
