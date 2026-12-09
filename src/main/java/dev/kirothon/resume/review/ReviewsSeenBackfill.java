package dev.kirothon.resume.review;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 새 평가 알림(요구사항 23)을 처음 켠 데이터베이스에서, 그 전에 받은 평가가 전부 '새 평가'로 뜨지 않게 한다.
 * 어떤 버전에도 열람 시각이 없을 때(열이 막 생긴 상태)에만 한 번, 평가가 있는 버전을 지금 본 것으로 표시한다.
 */
@Component
public class ReviewsSeenBackfill implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ReviewsSeenBackfill.class);

    private final JdbcTemplate jdbc;

    public ReviewsSeenBackfill(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        Integer seen = jdbc.queryForObject(
                "select count(*) from resume_version where reviews_seen_at is not null", Integer.class);
        if (seen != null && seen > 0) {
            return;
        }
        int n = jdbc.update("update resume_version set reviews_seen_at = current_timestamp "
                + "where exists (select 1 from review rv where rv.version_id = resume_version.id)");
        if (n > 0) {
            log.info("REVIEWS_SEEN_BACKFILLED versions={}", n);
        }
    }
}
