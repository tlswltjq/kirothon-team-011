package dev.kirothon.resume.user;

import dev.kirothon.resume.resume.ResumeRepository;
import dev.kirothon.resume.review.ReviewRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 쓰지 않는 빈 익명 계정을 지운다(요구사항 30). 만든 지 오래됐고 이력서도 남긴 평가도 없는 계정이 대상이다.
 * 지워진 계정의 브라우저는 다음 요청에서 401을 받고 새 익명 계정을 자동으로 받는다(잃는 데이터가 없다).
 */
@Component
public class EmptyAccountCleaner {
    private static final Logger log = LoggerFactory.getLogger(EmptyAccountCleaner.class);
    static final int BATCH = 500;

    private final AnonUserRepository users;
    private final ResumeRepository resumes;
    private final ReviewRepository reviews;
    private final TransactionTemplate tx;
    private final Duration maxAge;

    public EmptyAccountCleaner(AnonUserRepository users, ResumeRepository resumes, ReviewRepository reviews,
                               PlatformTransactionManager txManager,
                               @Value("${app.empty-account.max-age-days:30}") int maxAgeDays) {
        if (maxAgeDays < 1) {
            throw new IllegalArgumentException("app.empty-account.max-age-days must be at least 1");
        }
        this.users = users;
        this.resumes = resumes;
        this.reviews = reviews;
        this.tx = new TransactionTemplate(txManager);
        this.maxAge = Duration.ofDays(maxAgeDays);
    }

    @Scheduled(fixedDelay = 6 * 3_600_000L, initialDelay = 900_000L)
    void scheduled() {
        purge(Instant.now());
    }

    /** 한 번에 BATCH개까지 지운다. 지운 수를 돌려준다. */
    public int purge(Instant now) {
        List<UUID> candidates = users.findEmptyOlderThan(now.minus(maxAge), PageRequest.of(0, BATCH));
        int deleted = 0;
        for (UUID id : candidates) {
            // 첫 업로드·평가 제출과 같은 사용자 행 잠금으로 직렬화하고, 잠근 뒤 비어 있는지 다시 본다.
            Boolean gone;
            try {
                gone = tx.execute(status -> {
                    if (users.findByIdForUpdate(id).isEmpty()) {
                        return false;
                    }
                    if (resumes.existsByOwnerId(id) || reviews.existsByReviewerId(id)) {
                        return false;
                    }
                    users.deleteById(id);
                    return true;
                });
            } catch (org.springframework.dao.DataAccessException e) {
                // 한 계정이 잠겨 있어도(업로드·제출 중) 나머지는 계속 본다. 그 계정은 다음 실행에서 다시 본다.
                log.warn("EMPTY_ACCOUNT_PURGE_SKIPPED reason={}", e.getClass().getSimpleName());
                continue;
            }
            if (Boolean.TRUE.equals(gone)) {
                deleted++;
            }
        }
        if (deleted > 0) {
            log.info("EMPTY_ACCOUNTS_PURGED count={}", deleted);
        }
        return deleted;
    }
}
