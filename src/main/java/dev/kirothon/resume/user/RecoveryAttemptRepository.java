package dev.kirothon.resume.user;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface RecoveryAttemptRepository extends JpaRepository<RecoveryAttempt, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from RecoveryAttempt a where a.sessionHash = :hash")
    Optional<RecoveryAttempt> findForUpdate(@Param("hash") String hash);

    @Transactional
    @Modifying
    @Query("delete from RecoveryAttempt a where a.updatedAt < :before")
    int deleteOlderThan(@Param("before") Instant before);
}
