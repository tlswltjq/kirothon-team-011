package dev.kirothon.resume.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 요구사항 21: 한 시간 평가 수 상한. 상한을 2로 낮춰서 본다. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:review-rate-test;DB_CLOSE_DELAY=-1",
    "app.review.max-per-hour=2"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReviewRateLimitTest {
    static final String BODY = "{\"totalScore\":4,\"summary\":\"구조가 깔끔하고 핵심 성과가 잘 드러나는 이력서입니다. 수치를 더 넣어 보세요.\",\"pins\":[]}";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    int seq;

    @BeforeEach
    void clean() {
        for (String t : List.of("annotation", "review", "page_image", "mask_region", "mask_term", "draft_source",
                "resume_version", "resume", "anon_user")) {
            jdbc.update("delete from " + t);
        }
    }

    private String token() throws Exception {
        String body = mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nickname\":\"상한" + (++seq) + "\"}")).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private UUID publish(String token, String extra) throws Exception {
        String body = mvc.perform(multipart("/api/my/resumes")
                        .file(new MockMultipartFile("file", "r.pdf", "application/pdf", ResumePdfs.resume(extra)))
                        .param("title", "제목").param("targetRole", "백엔드 개발자").header("X-Anon-Token", token))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String rid = JsonPath.read(body, "$.resumeId");
        String hash = JsonPath.read(body, "$.version.preview.previewHash");
        mvc.perform(post("/api/my/resumes/" + rid + "/versions/1/publish").header("X-Anon-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewHash\":\"" + hash + "\",\"confirmed\":true}")).andExpect(status().isOk());
        return jdbc.queryForObject("select id from resume_version where resume_id = ?", UUID.class,
                UUID.fromString(rid));
    }

    private MvcResult submit(String token, UUID versionId) throws Exception {
        return mvc.perform(post("/api/versions/" + versionId + "/reviews").header("X-Anon-Token", token)
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andReturn();
    }

    @Test
    void req21_thirdReviewWithinAnHourIs429AndOldReviewsDoNotCount() throws Exception {
        UUID a = publish(token(), "a");
        UUID b = publish(token(), "b");
        UUID c = publish(token(), "c");
        String rater = token();
        String other = token();
        assertThat(submit(rater, a).getResponse().getStatus()).isEqualTo(201);
        assertThat(submit(rater, b).getResponse().getStatus()).isEqualTo(201);
        MvcResult third = submit(rater, c);
        assertThat(third.getResponse().getStatus()).isEqualTo(429);
        assertThat((String) JsonPath.read(third.getResponse().getContentAsString(), "$.code"))
                .isEqualTo("REVIEW_RATE_LIMITED");
        assertThat(jdbc.queryForObject("select count(*) from review", Integer.class)).isEqualTo(2);
        // 상한은 사용자별이다.
        assertThat(submit(other, c).getResponse().getStatus()).isEqualTo(201);
        // 한 시간이 지난 평가는 세지 않는다.
        jdbc.update("update review set created_at = ? where version_id = ?",
                Timestamp.from(Instant.now().minus(61, ChronoUnit.MINUTES)), a);
        assertThat(submit(rater, c).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void req21_parallelSubmitsCannotExceedTheLimit() throws Exception {
        List<UUID> targets = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            targets.add(publish(token(), "p" + i));
        }
        String rater = token();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(6);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
        for (UUID t : targets) {
            results.add(pool.submit(() -> {
                go.await();
                return submit(rater, t).getResponse().getStatus();
            }));
        }
        go.countDown();
        int created = 0;
        int limited = 0;
        for (java.util.concurrent.Future<Integer> f : results) {
            int status = f.get(30, java.util.concurrent.TimeUnit.SECONDS);
            if (status == 201) {
                created++;
            } else if (status == 429) {
                limited++;
            }
        }
        pool.shutdown();
        assertThat(created).isEqualTo(2);
        assertThat(limited).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from review", Integer.class)).isEqualTo(2);
    }
}
