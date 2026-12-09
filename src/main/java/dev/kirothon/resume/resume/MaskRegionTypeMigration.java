package dev.kirothon.resume.resume;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 예전 스키마의 mask_region.type은 H2 ENUM 열이라 그때의 종류(EMAIL, URL, PHONE, TERM, IMAGE)만 받는다.
 * 나중에 생긴 종류(MANUAL, IDNUM)를 저장할 수 있게 문자열 열로 한 번 바꾼다. 값은 그대로 남는다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MaskRegionTypeMigration implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(MaskRegionTypeMigration.class);

    private final JdbcTemplate jdbc;

    public MaskRegionTypeMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        migrate();
    }

    /** ENUM 열이었으면 true. */
    public boolean migrate() {
        List<String> types = jdbc.queryForList("select data_type from information_schema.columns "
                + "where upper(table_name) = 'MASK_REGION' and upper(column_name) = 'TYPE'", String.class);
        if (types.isEmpty() || !"ENUM".equalsIgnoreCase(types.get(0))) {
            return false;
        }
        jdbc.execute("alter table mask_region alter column type varchar(10) not null");
        log.info("MASK_REGION_TYPE_MIGRATED from=ENUM to=VARCHAR");
        return true;
    }
}
