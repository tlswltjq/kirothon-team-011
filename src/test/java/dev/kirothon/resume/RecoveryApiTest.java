package dev.kirothon.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.kirothon.resume.security.TokenHasher;
import dev.kirothon.resume.user.AnonUserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 작업 12: 복구 코드로 다른 브라우저에서 이어 쓰기(요구사항 14). */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:recovery-api-test;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RecoveryApiTest {
    @Autowired
    MockMvc mvc;
    @Autowired
    AnonUserRepository users;
    @Autowired
    JdbcTemplate jdbc;

    record Created(String token, String code) {
    }

    private Created create() throws Exception {
        String body = mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"복구테스트\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return new Created(JsonPath.read(body, "$.token"), JsonPath.read(body, "$.recoveryCode"));
    }

    private MockHttpServletRequestBuilder recover(String code, Cookie session) {
        MockHttpServletRequestBuilder b = post("/api/users/recover").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}");
        return session == null ? b : b.cookie(session);
    }

    private static Cookie sessionOf(MvcResult r) {
        return r.getResponse().getCookie("recovery_session");
    }

    @Test
    void req14_1_codeShownOnceAndOnlyHashStored() throws Exception {
        Created c = create();
        assertThat(c.code()).matches("[A-HJ-NP-Z2-9]{5}(-[A-HJ-NP-Z2-9]{5}){3}");
        // 평문은 어떤 컬럼에도 없다. 해시만 저장된다.
        String normalized = c.code().replace("-", "");
        assertThat(jdbc.queryForObject("select count(*) from anon_user where recovery_hash = ?", Integer.class,
                TokenHasher.sha256Hex(normalized))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from anon_user where recovery_hash in (?, ?)",
                Integer.class, c.code(), normalized)).isZero();
        // 이후 어떤 응답에도 코드가 다시 나오지 않는다.
        String me = mvc.perform(get("/api/users/me").header("X-Anon-Token", c.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(me).doesNotContain("recoveryCode").doesNotContain(c.code());
    }

    @Test
    void req14_2_correctCodeIssuesNewTokenAndInvalidatesOldOne() throws Exception {
        Created c = create();
        MvcResult r = mvc.perform(recover(c.code(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nickname").value("복구테스트"))
                .andExpect(jsonPath("$.recoveryCode").doesNotExist())
                .andReturn();
        String newToken = JsonPath.read(r.getResponse().getContentAsString(), "$.token");
        assertThat(newToken).isNotEqualTo(c.token());
        mvc.perform(get("/api/users/me").header("X-Anon-Token", newToken)).andExpect(status().isOk());
        mvc.perform(get("/api/users/me").header("X-Anon-Token", c.token()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void req14_2_codeAcceptsLowercaseSpacesAndNoDashes() throws Exception {
        Created c = create();
        String sloppy = " " + c.code().toLowerCase().replace("-", " ") + " ";
        mvc.perform(recover(sloppy, null)).andExpect(status().isOk());
    }

    @Test
    void req14_3_wrongCodeIs401AndSetsHttpOnlySessionCookie() throws Exception {
        create();
        MvcResult r = mvc.perform(recover("AAAAA-AAAAA-AAAAA-AAAAA", null))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_RECOVERY_CODE"))
                .andReturn();
        Cookie session = sessionOf(r);
        assertThat(session).isNotNull();
        assertThat(session.isHttpOnly()).isTrue();
        assertThat(session.getAttribute("SameSite")).isEqualTo("Strict");
        // 세션 id도 해시로만 저장된다.
        assertThat(jdbc.queryForObject("select count(*) from recovery_attempt where session_hash = ?",
                Integer.class, session.getValue())).isZero();
        for (String bad : new String[] {"", "short", "!!!!!-!!!!!-!!!!!-!!!!!", "A".repeat(200)}) {
            mvc.perform(recover(bad, session)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_RECOVERY_CODE"));
        }
    }

    @Test
    void req14_3_fiveConsecutiveFailuresLockSessionEvenForCorrectCode() throws Exception {
        Created c = create();
        Cookie session = sessionOf(mvc.perform(recover("AAAAA-AAAAA-AAAAA-AAAAA", null))
                .andExpect(status().isUnauthorized()).andReturn());
        for (int i = 0; i < 4; i++) {
            mvc.perform(recover("AAAAA-AAAAA-AAAAA-AAAAA", session)).andExpect(status().isUnauthorized());
        }
        mvc.perform(recover(c.code(), session))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RECOVERY_RATE_LIMITED"));
        // 잠긴 동안에는 토큰이 바뀌지 않는다.
        mvc.perform(get("/api/users/me").header("X-Anon-Token", c.token())).andExpect(status().isOk());

        // 잠금 시각이 지나면 다시 시도할 수 있다.
        jdbc.update("update recovery_attempt set locked_until = dateadd('MINUTE', -11, locked_until)");
        mvc.perform(recover(c.code(), session)).andExpect(status().isOk());
    }

    @Test
    void req14_3_successResetsFailureCount() throws Exception {
        Created c = create();
        Cookie session = sessionOf(mvc.perform(recover("AAAAA-AAAAA-AAAAA-AAAAA", null)).andReturn());
        for (int i = 0; i < 3; i++) {
            mvc.perform(recover("AAAAA-AAAAA-AAAAA-AAAAA", session)).andExpect(status().isUnauthorized());
        }
        mvc.perform(recover(c.code(), session)).andExpect(status().isOk());
        // 성공으로 횟수가 지워졌으므로 다시 4번 틀려도 잠기지 않는다.
        for (int i = 0; i < 4; i++) {
            mvc.perform(recover("AAAAA-AAAAA-AAAAA-AAAAA", session)).andExpect(status().isUnauthorized());
        }
        mvc.perform(recover(c.code(), session)).andExpect(status().isOk());
    }

    @Test
    void reissueReplacesCodeAndRequiresToken() throws Exception {
        Created c = create();
        mvc.perform(post("/api/users/me/recovery-code")).andExpect(status().isUnauthorized());
        String body = mvc.perform(post("/api/users/me/recovery-code").header("X-Anon-Token", c.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String fresh = JsonPath.read(body, "$.recoveryCode");
        assertThat(fresh).isNotEqualTo(c.code());
        mvc.perform(recover(c.code(), null)).andExpect(status().isUnauthorized());
        mvc.perform(recover(fresh, null)).andExpect(status().isOk());
    }

    @Test
    void malformedBodyIs400() throws Exception {
        mvc.perform(post("/api/users/recover").contentType(MediaType.APPLICATION_JSON).content("nope"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }
}
