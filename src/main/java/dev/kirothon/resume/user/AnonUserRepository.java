package dev.kirothon.resume.user;

import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface AnonUserRepository extends JpaRepository<AnonUser, UUID> {
    Optional<AnonUser> findByTokenHash(String tokenHash);

    Optional<AnonUser> findByRecoveryHash(String recoveryHash);

    /** 복구가 동시에 두 번 들어와도 토큰 교체가 하나씩 일어나도록 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AnonUser u where u.recoveryHash = :hash")
    Optional<AnonUser> findByRecoveryHashForUpdate(@Param("hash") String hash);

    /** 업로드와 계정 삭제를 직렬화한다(삭제된 사용자에게 이력서가 생기지 않게). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AnonUser u where u.id = :id")
    Optional<AnonUser> findByIdForUpdate(@Param("id") UUID id);

    Optional<AnonUser> findBySampleTrueAndNickname(String nickname);

    @Transactional
    @Modifying
    @Query("update AnonUser u set u.sample = true where u.id = :id")
    int markSample(@Param("id") UUID id);

    @Transactional
    @Modifying
    @Query("update AnonUser u set u.recoveryHash = :hash where u.id = :id")
    int replaceRecoveryHash(@Param("id") UUID id, @Param("hash") String hash);

    /** 오래됐고 이력서도 남긴 평가도 없는 익명 계정(요구사항 30). 샘플 계정은 뺀다. */
    @Query("select u.id from AnonUser u where u.sample = false and u.createdAt < :before "
            + "and not exists (select 1 from Resume r where r.ownerId = u.id) "
            + "and not exists (select 1 from Review rv where rv.reviewerId = u.id) order by u.createdAt asc")
    java.util.List<UUID> findEmptyOlderThan(@Param("before") java.time.Instant before,
                                            org.springframework.data.domain.Pageable page);
}
