package dev.kirothon.resume.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:schema-fixups-test;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class SchemaFixupsTest {
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    SchemaFixups fixups;

    private int insertRegion(String type) {
        return jdbc.update("insert into mask_region (version_id, page_no, type, x, y, w, h) values (?, 1, ?, 0, 0, 1, 1)",
                UUID.randomUUID(), type);
    }

    @Test
    void newSchemaHasNoValueListConstraintOnMaskType() {
        // 종류 열은 평범한 문자열 열이라, 앞으로 생길 종류 이름도 그대로 들어간다.
        assertThat(fixups.dropMaskTypeChecks()).isZero();
        assertThat(insertRegion("FUTURE")).isEqualTo(1);
        jdbc.update("delete from mask_region");
    }

    @Test
    void leftoverValueListConstraintIsDropped() {
        jdbc.update("delete from mask_region");
        jdbc.execute("alter table mask_region add constraint old_type_check "
                + "check (type in ('EMAIL','URL','PHONE','TERM','IMAGE','MANUAL'))");
        assertThatThrownBy(() -> insertRegion("ADDRESS")).isInstanceOf(Exception.class);
        assertThat(fixups.dropMaskTypeChecks()).isEqualTo(1);
        assertThat(insertRegion("ADDRESS")).isEqualTo(1);
        assertThat(fixups.dropMaskTypeChecks()).isZero();
        jdbc.update("delete from mask_region");
    }

    @Test
    void reviewsSeenBackfillRunsOnlyOncePerDatabase() {
        // 기동 때 이미 한 번 돌았다. 그 뒤에는 열람 기록이 하나도 없어도 다시 돌지 않는다.
        UUID resume = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("insert into resume_version (id, resume_id, version_no, status, page_count, extracted_text, "
                + "preview_hash, created_at) values (?, ?, 1, 'PUBLISHED', 1, '', 'h', ?)", version, resume, now);
        jdbc.update("insert into review (id, version_id, reviewer_id, total_score, summary, sample, created_at) "
                + "values (?, ?, ?, 4, 's', false, ?)", UUID.randomUUID(), version, UUID.randomUUID(), now);
        assertThat(fixups.backfillReviewsSeen()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from resume_version where reviews_seen_at is not null",
                Integer.class)).isZero();

        // 표식이 없는 데이터베이스(알림 기능 이전)에서는 한 번 돈다.
        jdbc.update("delete from app_meta where k = ?", SchemaFixups.SEEN_BACKFILL);
        assertThat(fixups.backfillReviewsSeen()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from resume_version where reviews_seen_at is not null",
                Integer.class)).isEqualTo(1);
        jdbc.update("delete from review");
        jdbc.update("delete from resume_version");
    }
}
