package dev.kirothon.resume.resume;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 기동 때 한 번씩 확인하는 스키마·데이터 손질. 스키마 자동 갱신(ddl-auto=update)이 해 주지 않는 것만 다룬다. */
@Component
public class SchemaFixups implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SchemaFixups.class);
    static final String SEEN_BACKFILL = "reviews_seen_backfill";

    private final JdbcTemplate jdbc;

    public SchemaFixups(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        dropMaskTypeChecks();
        backfillReviewsSeen();
    }

    /**
     * mask_region.type에 값 목록 CHECK 제약이 남아 있으면 없앤다. 그 제약은 만들어질 때의 종류만 받아서,
     * 나중에 생긴 종류(예: ADDRESS)를 저장하지 못하게 한다. 없앤 개수를 돌려준다.
     */
    public int dropMaskTypeChecks() {
        List<String> names = jdbc.queryForList("select tc.constraint_name from information_schema.table_constraints tc "
                + "join information_schema.check_constraints cc on cc.constraint_name = tc.constraint_name "
                + "and cc.constraint_schema = tc.constraint_schema "
                + "where upper(tc.table_name) = 'MASK_REGION' and tc.constraint_type = 'CHECK' "
                + "and cc.check_clause like '%\"TYPE\" IN%'", String.class);
        for (String name : names) {
            jdbc.execute("alter table mask_region drop constraint \"" + name.replace("\"", "\"\"") + "\"");
        }
        if (!names.isEmpty()) {
            log.info("MASK_TYPE_CHECK_DROPPED count={}", names.size());
        }
        return names.size();
    }

    /**
     * 새 평가 알림(요구사항 23)이 생기기 전에 받은 평가가 전부 '새 평가'로 뜨지 않게, 평가가 있는 버전을
     * 지금 본 것으로 표시한다. 데이터베이스마다 딱 한 번만 한다(표식 행으로 기억). 했으면 true.
     */
    public boolean backfillReviewsSeen() {
        jdbc.execute("create table if not exists app_meta (k varchar(64) primary key, v varchar(255))");
        Integer done = jdbc.queryForObject("select count(*) from app_meta where k = ?", Integer.class, SEEN_BACKFILL);
        if (done != null && done > 0) {
            return false;
        }
        int n = jdbc.update("update resume_version set reviews_seen_at = current_timestamp "
                + "where reviews_seen_at is null "
                + "and exists (select 1 from review rv where rv.version_id = resume_version.id)");
        jdbc.update("insert into app_meta (k, v) values (?, ?)", SEEN_BACKFILL, String.valueOf(n));
        if (n > 0) {
            log.info("REVIEWS_SEEN_BACKFILLED versions={}", n);
        }
        return true;
    }
}
