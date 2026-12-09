package dev.kirothon.resume.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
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

/** 요구사항 16: 이력서 삭제와 내 데이터 지우기. 전용 H2 메모리 DB를 쓴다. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:delete-api-test;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DeleteApiTest {
    static final String SUMMARY = "구조가 깔끔하고 핵심 성과가 잘 드러나는 이력서입니다. 수치를 더 넣어 보세요.";
    static final List<String> TABLES = List.of("annotation", "review", "page_image", "mask_region", "mask_term",
            "draft_source", "resume_version", "resume");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    record User(String token, String code) {
    }

    record Pub(String resumeId, UUID versionId) {
    }

    @BeforeEach
    void clean() {
        for (String t : TABLES) {
            jdbc.update("delete from " + t);
        }
        jdbc.update("delete from anon_user");
    }

    private User user() throws Exception {
        String body = mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nickname\":\"삭제테스트\"}")).andReturn().getResponse().getContentAsString();
        return new User(JsonPath.read(body, "$.token"), JsonPath.read(body, "$.recoveryCode"));
    }

    private Pub resume(String token, boolean publish) throws Exception {
        String body = mvc.perform(multipart("/api/my/resumes")
                        .file(new MockMultipartFile("file", "r.pdf", "application/pdf", ResumePdfs.resume("")))
                        .param("title", "제목").param("targetRole", "백엔드 개발자").header("X-Anon-Token", token))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String rid = JsonPath.read(body, "$.resumeId");
        if (publish) {
            String hash = JsonPath.read(body, "$.version.preview.previewHash");
            mvc.perform(post("/api/my/resumes/" + rid + "/versions/1/publish").header("X-Anon-Token", token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"previewHash\":\"" + hash + "\",\"confirmed\":true}")).andExpect(status().isOk());
        }
        return new Pub(rid, jdbc.queryForObject("select id from resume_version where resume_id = ?", UUID.class,
                UUID.fromString(rid)));
    }

    private void review(String token, UUID versionId) throws Exception {
        mvc.perform(post("/api/versions/" + versionId + "/reviews").header("X-Anon-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"totalScore\":4,\"summary\":\"" + SUMMARY
                        + "\",\"pins\":[{\"page\":1,\"x\":0.5,\"y\":0.5,\"comment\":\"여기를 고쳐 보세요\"}]}"))
                .andExpect(status().isCreated());
    }

    private int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    @Test
    void req16_1_deleteRemovesResumeVersionsImagesAndReceivedReviews() throws Exception {
        User owner = user();
        User reviewer = user();
        Pub p = resume(owner.token(), true);
        review(reviewer.token(), p.versionId());
        // 지우지 않을 다른 사람의 이력서와 평가
        Pub keep = resume(reviewer.token(), true);
        review(owner.token(), keep.versionId());

        mvc.perform(delete("/api/my/resumes/" + p.resumeId()).header("X-Anon-Token", owner.token()))
                .andExpect(status().isNoContent());

        assertThat(count("resume")).isEqualTo(1);
        assertThat(count("resume_version")).isEqualTo(1);
        assertThat(count("review")).isEqualTo(1);
        assertThat(count("annotation")).isEqualTo(1);
        for (String t : List.of("page_image", "mask_region")) {
            assertThat(jdbc.queryForObject("select count(*) from " + t + " where version_id = ?", Integer.class,
                    p.versionId())).as(t).isZero();
        }
        mvc.perform(get("/api/my/resumes").header("X-Anon-Token", owner.token()))
                .andExpect(jsonPath("$.length()").value(0));
        // 평가자에게도 더는 보이지 않는다.
        mvc.perform(get("/api/versions/" + p.versionId() + "/pages/1").header("X-Anon-Token", reviewer.token()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/review-queue/next").header("X-Anon-Token", user().token()))
                .andExpect(jsonPath("$.versionId").value(keep.versionId().toString()));
        // 두 번 지우면 404
        mvc.perform(delete("/api/my/resumes/" + p.resumeId()).header("X-Anon-Token", owner.token()))
                .andExpect(status().isNotFound());
    }

    @Test
    void req16_1_draftWithOriginalPdfIsDeletedToo() throws Exception {
        User owner = user();
        Pub p = resume(owner.token(), false);
        assertThat(count("draft_source")).isEqualTo(1);
        mvc.perform(delete("/api/my/resumes/" + p.resumeId()).header("X-Anon-Token", owner.token()))
                .andExpect(status().isNoContent());
        for (String t : TABLES) {
            assertThat(count(t)).as(t).isZero();
        }
    }

    @Test
    void req16_2_deleteIsOwnerOnly() throws Exception {
        User owner = user();
        User other = user();
        Pub p = resume(owner.token(), true);
        mvc.perform(delete("/api/my/resumes/" + p.resumeId()).header("X-Anon-Token", other.token()))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/my/resumes/" + p.resumeId())).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/my/resumes/not-a-uuid").header("X-Anon-Token", owner.token()))
                .andExpect(status().isNotFound());
        assertThat(count("resume")).isEqualTo(1);
    }

    @Test
    void req16_3_deleteAccountRemovesOwnDataInvalidatesTokenAndCodeButKeepsGivenReviews() throws Exception {
        User me = user();
        User other = user();
        Pub mine = resume(me.token(), true);
        resume(me.token(), false);
        review(other.token(), mine.versionId());
        Pub theirs = resume(other.token(), true);
        review(me.token(), theirs.versionId());

        mvc.perform(delete("/api/users/me").header("X-Anon-Token", me.token()))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/users/me").header("X-Anon-Token", me.token())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/users/recover").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + me.code() + "\"}")).andExpect(status().isUnauthorized());
        assertThat(count("anon_user")).isEqualTo(1);
        assertThat(count("resume")).isEqualTo(1);
        assertThat(count("draft_source")).isZero();
        // 내가 써 준 평가는 상대 이력서에 남는다.
        mvc.perform(get("/api/my/resumes/" + theirs.resumeId() + "/versions/1/reviews")
                        .header("X-Anon-Token", other.token()))
                .andExpect(jsonPath("$.length()").value(1));
        assertThat(count("review")).isEqualTo(1);
        assertThat(count("annotation")).isEqualTo(1);
    }

    @Test
    void recoverWithNullBodyIs401NotServerError() throws Exception {
        mvc.perform(post("/api/users/recover").contentType(MediaType.APPLICATION_JSON).content("null"))
                .andExpect(status().is4xxClientError());
    }
}
