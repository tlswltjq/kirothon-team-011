package dev.kirothon.resume.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 요구사항 22: 접속 주소별 계정 발급 상한. 상한을 2로 낮춰서 본다. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:signup-rate-test;DB_CLOSE_DELAY=-1",
    "app.signup.max-per-hour=2"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SignupRateLimitApiTest {
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    private static MockHttpServletRequestBuilder signup(String address) {
        return post("/api/users").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"발급상한\"}")
                .with(r -> {
                    r.setRemoteAddr(address);
                    return r;
                });
    }

    @Test
    void req22_thirdSignupFromSameAddressIs429AndCreatesNoUser() throws Exception {
        mvc.perform(signup("203.0.113.7")).andExpect(status().isCreated());
        mvc.perform(signup("203.0.113.7")).andExpect(status().isCreated());
        mvc.perform(signup("203.0.113.7")).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("SIGNUP_RATE_LIMITED"));
        assertThat(jdbc.queryForObject("select count(*) from anon_user", Integer.class)).isEqualTo(2);
        // 다른 주소는 영향이 없다.
        mvc.perform(signup("203.0.113.8")).andExpect(status().isCreated());
    }
}
