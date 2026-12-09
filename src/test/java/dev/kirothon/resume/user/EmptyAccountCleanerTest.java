package dev.kirothon.resume.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 요구사항 30: 오래된 빈 익명 계정 정리. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:empty-account-test;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EmptyAccountCleanerTest {
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    EmptyAccountCleaner cleaner;

    @BeforeEach
    void clean() {
        for (String t : List.of("annotation", "review", "resume_version", "resume", "anon_user")) {
            jdbc.update("delete from " + t);
        }
    }

    private String token(String nick) throws Exception {
        return JsonPath.read(mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nickname\":\"" + nick + "\"}")).andReturn().getResponse().getContentAsString(), "$.token");
    }

    private UUID idOf(String nick) {
        return jdbc.queryForObject("select id from anon_user where nickname = ?", UUID.class, nick);
    }

    private void age(String nick, int days) {
        jdbc.update("update anon_user set created_at = ? where nickname = ?",
                Timestamp.from(Instant.now().minus(days, ChronoUnit.DAYS)), nick);
    }

    @Test
    void req30_onlyOldAccountsWithNoResumeAndNoReviewAreDeleted() throws Exception {
        String oldEmpty = token("오래된빈");
        token("새로운빈");
        token("오래된주인");
        token("오래된평가자");
        Timestamp now = Timestamp.from(Instant.now());
        UUID resume = UUID.randomUUID();
        jdbc.update("insert into resume (id, owner_id, title, target_role, sample, created_at) values (?, ?, 't', 'r', false, ?)",
                resume, idOf("오래된주인"), now);
        jdbc.update("insert into review (id, version_id, reviewer_id, total_score, summary, sample, created_at) "
                + "values (?, ?, ?, 4, 's', false, ?)", UUID.randomUUID(), UUID.randomUUID(), idOf("오래된평가자"), now);
        jdbc.update("insert into anon_user (id, nickname, token_hash, sample, created_at) values (?, '샘플', ?, true, ?)",
                UUID.randomUUID(), "a".repeat(64), Timestamp.from(Instant.now().minus(90, ChronoUnit.DAYS)));
        age("오래된빈", 31);
        age("오래된주인", 31);
        age("오래된평가자", 31);
        age("새로운빈", 29);

        assertThat(cleaner.purge(Instant.now())).isEqualTo(1);
        assertThat(jdbc.queryForList("select nickname from anon_user order by nickname", String.class))
                .containsExactlyInAnyOrder("새로운빈", "오래된주인", "오래된평가자", "샘플");
        // 지워진 계정의 토큰은 401이고, 다시 돌려도 더 지울 것이 없다.
        assertThat(mvc.perform(get("/api/users/me").header("X-Anon-Token", oldEmpty)).andReturn().getResponse()
                .getStatus()).isEqualTo(401);
        assertThat(cleaner.purge(Instant.now())).isZero();
    }
}
