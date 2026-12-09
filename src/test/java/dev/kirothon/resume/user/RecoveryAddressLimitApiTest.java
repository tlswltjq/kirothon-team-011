package dev.kirothon.resume.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 요구사항 14.3 보완: 쿠키 없이(매번 새 세션으로) 틀려도 주소 기준 상한에 걸린다. 상한을 3으로 낮춰서 본다. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:recovery-address-test;DB_CLOSE_DELAY=-1",
    "app.recovery.max-failures-per-hour=3"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RecoveryAddressLimitApiTest {
    @Autowired
    MockMvc mvc;

    private static MockHttpServletRequestBuilder recover(String address, String code) {
        return post("/api/users/recover").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}").with(r -> {
                    r.setRemoteAddr(address);
                    return r;
                });
    }

    @Test
    void cookielessWrongGuessesAreCappedPerAddressAndEvenTheRightCodeIsRefusedWhileBlocked() throws Exception {
        String created = mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nickname\":\"복구주소\"}")).andReturn().getResponse().getContentAsString();
        String code = JsonPath.read(created, "$.recoveryCode");
        String wrong = "AAAAA-AAAAA-AAAAA-AAAAA";
        for (int i = 0; i < 3; i++) {
            mvc.perform(recover("198.51.100.9", wrong)).andExpect(status().isUnauthorized());
        }
        mvc.perform(recover("198.51.100.9", wrong)).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RECOVERY_RATE_LIMITED"));
        mvc.perform(recover("198.51.100.9", code)).andExpect(status().isTooManyRequests());
        // 다른 주소는 영향이 없고, 올바른 코드는 통한다.
        String ok = mvc.perform(recover("198.51.100.10", code)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat((String) JsonPath.read(ok, "$.token")).isNotBlank();
    }
}
