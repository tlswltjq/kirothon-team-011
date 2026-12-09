package dev.kirothon.resume.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.kirothon.resume.review.RandomPicker;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 요구사항 15: fair 노출(평가 적은 이력서 먼저, 평가를 써 준 사람의 이력서 먼저). 기본값 uniform은 ReviewApiTest가 본다. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:fair-queue-test;DB_CLOSE_DELAY=-1",
    "app.review-queue.mode=fair"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FairQueueApiTest.PickerConfig.class)
class FairQueueApiTest {
    static final String SUMMARY = "구조가 깔끔하고 핵심 성과가 잘 드러나는 이력서입니다. 수치를 더 넣어 보세요.";

    static class FixedPicker implements RandomPicker {
        volatile int index;

        @Override
        public int pick(int size) {
            return Math.min(index, size - 1);
        }
    }

    @TestConfiguration
    static class PickerConfig {
        @Bean
        @Primary
        FixedPicker fairFixedPicker() {
            return new FixedPicker();
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    FixedPicker picker;

    int seq;

    @BeforeEach
    void clean() {
        for (String t : List.of("annotation", "review", "page_image", "mask_region", "mask_term", "draft_source",
                "resume_version", "resume", "anon_user")) {
            jdbc.update("delete from " + t);
        }
        picker.index = 0;
    }

    private String token() throws Exception {
        String body = mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nickname\":\"공정" + (++seq) + "\"}")).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    /** 이력서 v1을 올려 게시하고 버전 id를 돌려준다. */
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

    private void review(String token, UUID versionId) throws Exception {
        mvc.perform(post("/api/versions/" + versionId + "/reviews").header("X-Anon-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"totalScore\":4,\"summary\":\"" + SUMMARY + "\",\"pins\":[]}"))
                .andExpect(status().isCreated());
    }

    private UUID next(String token) throws Exception {
        MvcResult r = mvc.perform(get("/api/review-queue/next").header("X-Anon-Token", token)).andReturn();
        if (r.getResponse().getStatus() == 204) {
            return null;
        }
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return UUID.fromString(JsonPath.read(r.getResponse().getContentAsString(), "$.versionId"));
    }

    /** 무작위 선택 위치를 바꿔 가며 나올 수 있는 후보를 모두 모은다. */
    private List<UUID> reachable(String token) throws Exception {
        java.util.LinkedHashSet<UUID> out = new java.util.LinkedHashSet<>();
        for (int i = 0; i < 5; i++) {
            picker.index = i;
            out.add(next(token));
        }
        picker.index = 0;
        return List.copyOf(out);
    }

    @Test
    void policyEndpointReportsFair() throws Exception {
        mvc.perform(get("/api/review-queue/policy").header("X-Anon-Token", token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("fair"));
    }

    @Test
    void req15_1_versionWithFewerReviewsComesFirst() throws Exception {
        UUID a = publish(token(), "a");
        UUID b = publish(token(), "b");
        review(token(), a);
        // 평가자는 이력서가 없는 제3자다. a는 평가 1개, b는 0개 → b만 나온다.
        assertThat(reachable(token())).containsExactly(b);
    }

    @Test
    void req15_2_ownerWhoReviewedOthersIsShownFirst() throws Exception {
        String ownerA = token();
        UUID a = publish(ownerA, "a");
        UUID b = publish(token(), "b");
        UUID c = publish(token(), "c");
        review(ownerA, c);
        // a: 0 - 1 = -1, b: 0, c: 1 → a만 나온다.
        assertThat(reachable(token())).containsExactly(a);
    }

    @Test
    void req15_2_creditIsCappedAtThree() throws Exception {
        String busy = token();
        UUID busyResume = publish(busy, "busy");
        String three = token();
        UUID threeResume = publish(three, "three");
        // busy는 5번, three는 3번 평가한다(대상은 서로 다른 사람의 이력서 5개).
        for (int i = 0; i < 5; i++) {
            UUID target = publish(token(), "t" + i);
            review(busy, target);
            if (i < 3) {
                review(three, target);
            }
        }
        // 둘 다 우선순위 0 - 3 = -3으로 같다 → 둘 다 나올 수 있고 다른 후보는 안 나온다.
        assertThat(reachable(token())).containsExactlyInAnyOrder(busyResume, threeResume);
    }

    @Test
    void req15_3_everyCandidateIsEventuallyServedAndTiesAreRandom() throws Exception {
        String ownerA = token();
        UUID a = publish(ownerA, "a");
        UUID b = publish(token(), "b");
        UUID c = publish(token(), "c");
        // 아무도 평가하지 않았으면 모두 같은 우선순위 → 균등 무작위(세 후보 모두 나올 수 있다).
        String reviewer = token();
        assertThat(reachable(reviewer)).containsExactlyInAnyOrder(a, b, c);

        // 평가를 한 번도 안 한 사람의 이력서도 빠지지 않는다: 앞선 후보를 평가하면 차례가 온다.
        review(ownerA, c);
        assertThat(next(reviewer)).isEqualTo(a);
        review(reviewer, a);
        assertThat(next(reviewer)).isEqualTo(b);
        review(reviewer, b);
        assertThat(next(reviewer)).isEqualTo(c);
        review(reviewer, c);
        assertThat(next(reviewer)).isNull();
    }

    @Test
    void req15_4_ownResumeAndAlreadyReviewedStayExcluded() throws Exception {
        String me = token();
        publish(me, "mine");
        UUID other = publish(token(), "other");
        assertThat(reachable(me)).containsExactly(other);
        review(me, other);
        assertThat(next(me)).isNull();
    }
}
