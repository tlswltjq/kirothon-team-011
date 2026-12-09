package dev.kirothon.resume.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 제출 당시 스키마(ENUM 열, 5종)에서 올라온 DB도 새 종류를 저장할 수 있어야 한다. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:mask-type-migration-test;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class MaskRegionTypeMigrationTest {
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    MaskRegionTypeMigration migration;

    private int insert(String type) {
        return jdbc.update("insert into mask_region (version_id, page_no, type, x, y, w, h) values (?, 1, ?, 0, 0, 1, 1)",
                UUID.randomUUID(), type);
    }

    @Test
    void oldEnumColumnBecomesVarcharAndKeepsRows() {
        // 새 스키마는 처음부터 문자열 열이라 옮길 것이 없다.
        assertThat(migration.migrate()).isFalse();

        jdbc.execute("delete from mask_region");
        jdbc.execute("alter table mask_region drop column type");
        jdbc.execute("alter table mask_region add column type enum('EMAIL','URL','PHONE','TERM','IMAGE') not null");
        insert("EMAIL");
        assertThatThrownBy(() -> insert("MANUAL")).isInstanceOf(Exception.class);

        assertThat(migration.migrate()).isTrue();
        assertThat(insert("MANUAL")).isEqualTo(1);
        assertThat(insert("IDNUM")).isEqualTo(1);
        assertThat(jdbc.queryForList("select type from mask_region order by id", String.class))
                .containsExactly("EMAIL", "MANUAL", "IDNUM");
        assertThat(migration.migrate()).isFalse();
        jdbc.execute("delete from mask_region");
    }
}
