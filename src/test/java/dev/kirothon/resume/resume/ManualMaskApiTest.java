package dev.kirothon.resume.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 작업 15: 수동 박스 마스킹(요구사항 13). 전용 H2 메모리 DB를 쓴다. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:manual-mask-test;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ManualMaskApiTest {
    @Autowired
    MockMvc mvc;

    record Up(String base, String hash) {
    }

    private String newToken() throws Exception {
        String body = mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nickname\":\"테스터\"}")).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private Up upload(String token, byte[] pdf) throws Exception {
        String body = mvc.perform(multipart("/api/my/resumes")
                        .file(new MockMultipartFile("file", "resume.pdf", "application/pdf", pdf))
                        .param("title", "수동 마스킹").param("targetRole", "백엔드 개발자")
                        .header("X-Anon-Token", token))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String resumeId = JsonPath.read(body, "$.resumeId");
        return new Up("/api/my/resumes/" + resumeId + "/versions/1",
                JsonPath.read(body, "$.version.preview.previewHash"));
    }

    private ResultActions add(String token, Up u, String json) throws Exception {
        return mvc.perform(post(u.base() + "/manual-masks").header("X-Anon-Token", token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String box(int page, double x, double y, double w, double h) {
        return "{\"page\":" + page + ",\"x\":" + x + ",\"y\":" + y + ",\"w\":" + w + ",\"h\":" + h + "}";
    }

    private BufferedImage page1(String token, Up u) throws Exception {
        byte[] png = mvc.perform(get(u.base() + "/pages/1").header("X-Anon-Token", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    private ResultActions publish(String token, Up u, String hash) throws Exception {
        return mvc.perform(post(u.base() + "/publish").header("X-Anon-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"previewHash\":\"" + hash + "\",\"confirmed\":true}"));
    }

    @Test
    void req13_1_13_2_addPaintsBoxBlackAndDeleteRestoresPreview() throws Exception {
        String token = newToken();
        Up u = upload(token, ResumePdfs.resume(""));
        // 쪽 아래쪽 빈 곳(본문·사진과 겹치지 않음)
        BufferedImage before = page1(token, u);
        int px = (int) (0.5 * before.getWidth());
        int py = (int) (0.8 * before.getHeight());
        assertThat(before.getRGB(px, py) & 0xFFFFFF).isEqualTo(0xFFFFFF);

        String body = add(token, u, box(1, 0.4, 0.75, 0.2, 0.1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preview.counts.MANUAL").value(1))
                .andExpect(jsonPath("$.preview.counts.EMAIL").value(1))
                .andExpect(jsonPath("$.preview.manualMasks.length()").value(1))
                .andExpect(jsonPath("$.preview.manualMasks[0].page").value(1))
                .andReturn().getResponse().getContentAsString();
        String hash2 = JsonPath.read(body, "$.preview.previewHash");
        assertThat(hash2).isNotEqualTo(u.hash());
        double x = ((Number) JsonPath.read(body, "$.preview.manualMasks[0].x")).doubleValue();
        double w = ((Number) JsonPath.read(body, "$.preview.manualMasks[0].w")).doubleValue();
        assertThat(x).isCloseTo(0.4, within(0.002));
        assertThat(w).isCloseTo(0.2, within(0.003));

        BufferedImage after = page1(token, u);
        assertThat(after.getRGB(px, py) & 0xFFFFFF).isZero();
        // 박스 밖은 그대로
        assertThat(after.getRGB((int) (0.2 * after.getWidth()), py) & 0xFFFFFF).isEqualTo(0xFFFFFF);

        int id = JsonPath.read(body, "$.preview.manualMasks[0].id");
        mvc.perform(delete(u.base() + "/manual-masks/" + id).header("X-Anon-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preview.counts.MANUAL").value(0))
                .andExpect(jsonPath("$.preview.manualMasks").isEmpty())
                .andExpect(jsonPath("$.preview.previewHash").value(u.hash()));
        assertThat(page1(token, u).getRGB(px, py) & 0xFFFFFF).isEqualTo(0xFFFFFF);
        // 지운 id를 다시 지우면 404
        mvc.perform(delete(u.base() + "/manual-masks/" + id).header("X-Anon-Token", token))
                .andExpect(status().isNotFound());
    }

    @Test
    void req13_3_invalidBoxesRejectedAndPreviewKept() throws Exception {
        String token = newToken();
        Up u = upload(token, ResumePdfs.resume(""));
        String[] bad = {
            box(1, 0.9, 0.1, 0.2, 0.1),          // 오른쪽 밖
            box(1, 0.1, 0.95, 0.1, 0.1),         // 아래쪽 밖
            box(1, -0.1, 0.1, 0.2, 0.1),         // 음수
            box(1, 0.1, 0.1, 0.001, 0.2),        // 너비 4픽셀 미만
            box(1, 0.1, 0.1, 0.2, 0.0005),       // 높이 4픽셀 미만
            box(2, 0.1, 0.1, 0.2, 0.1),          // 없는 쪽
            box(0, 0.1, 0.1, 0.2, 0.1),
            "{\"page\":1,\"x\":0.1,\"y\":0.1,\"w\":0.2}",
            "{\"page\":1.5,\"x\":0.1,\"y\":0.1,\"w\":0.2,\"h\":0.1}",
        };
        for (String json : bad) {
            add(token, u, json).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(get(u.base()).header("X-Anon-Token", token))
                .andExpect(jsonPath("$.preview.previewHash").value(u.hash()))
                .andExpect(jsonPath("$.preview.manualMasks").isEmpty());
    }

    @Test
    void req13_3_moreThanFiftyPerPageRejected() throws Exception {
        String token = newToken();
        Up u = upload(token, ResumePdfs.resume(""));
        for (int i = 0; i < 50; i++) {
            double x = 0.02 + (i % 10) * 0.09;
            double y = 0.5 + (i / 10) * 0.05;
            add(token, u, box(1, x, y, 0.05, 0.02)).andExpect(status().isOk());
        }
        add(token, u, box(1, 0.1, 0.9, 0.05, 0.02)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get(u.base()).header("X-Anon-Token", token))
                .andExpect(jsonPath("$.preview.counts.MANUAL").value(50));
    }

    @Test
    void req13_4_13_6_manualMasksSurviveTermChangeAndArePublished() throws Exception {
        String token = newToken();
        Up u = upload(token, ResumePdfs.resume(""));
        add(token, u, box(1, 0.4, 0.75, 0.2, 0.1)).andExpect(status().isOk());
        String body = mvc.perform(put(u.base() + "/mask-terms").header("X-Anon-Token", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"terms\":[\"" + ResumePdfs.NAME + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preview.counts.MANUAL").value(1))
                .andExpect(jsonPath("$.preview.counts.TERM").value(1))
                .andExpect(jsonPath("$.preview.manualMasks.length()").value(1))
                .andReturn().getResponse().getContentAsString();
        String hash = JsonPath.read(body, "$.preview.previewHash");
        BufferedImage img = page1(token, u);
        assertThat(img.getRGB(img.getWidth() / 2, (int) (0.8 * img.getHeight())) & 0xFFFFFF).isZero();

        // 예전 해시로는 게시할 수 없고, 최신 해시로 게시하면 수동 영역 픽셀 검사를 통과한다.
        publish(token, u, u.hash()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PREVIEW_OUTDATED"));
        publish(token, u, hash).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));

        // 게시 후에는 추가·삭제 모두 409, 게시된 이미지에 박스가 남아 있다.
        add(token, u, box(1, 0.1, 0.9, 0.1, 0.05)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_PUBLISHED"));
        mvc.perform(delete(u.base() + "/manual-masks/1").header("X-Anon-Token", token))
                .andExpect(status().isConflict());
        BufferedImage published = page1(token, u);
        assertThat(published.getRGB(published.getWidth() / 2, (int) (0.8 * published.getHeight())) & 0xFFFFFF)
                .isZero();
    }

    @Test
    void req13_5_scannedPdfBecomesDraftWithWarningAndNeedsManualMaskToPublish() throws Exception {
        String token = newToken();
        Up u = upload(token, ResumePdfs.scanned());
        mvc.perform(get(u.base()).header("X-Anon-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.preview.noText").value(true))
                .andExpect(jsonPath("$.preview.warnings[0]").value(org.hamcrest.Matchers.containsString("직접")))
                // 쪽 전체를 덮는 스캔 이미지는 자동으로 가리지 않는다(가리면 쪽이 통째로 검게 된다).
                .andExpect(jsonPath("$.preview.counts.IMAGE").value(0));
        BufferedImage img = page1(token, u);
        assertThat(img.getRGB(img.getWidth() / 2, img.getHeight() / 2) & 0xFFFFFF).isNotZero();

        publish(token, u, u.hash()).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MANUAL_MASK_REQUIRED"));

        String body = add(token, u, box(1, 0.1, 0.05, 0.5, 0.1)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        publish(token, u, JsonPath.read(body, "$.preview.previewHash")).andExpect(status().isOk());

        // 텍스트가 없는 버전의 변경 비교는 '텍스트 없음'으로 표시한다.
        String resumeBase = u.base().replace("/versions/1", "");
        mvc.perform(multipart(resumeBase + "/versions")
                .file(new MockMultipartFile("file", "v2.pdf", "application/pdf", ResumePdfs.resume("")))
                .header("X-Anon-Token", token)).andExpect(status().isCreated());
        mvc.perform(get(resumeBase + "/versions/2/diff").header("X-Anon-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noText").value(true));
    }

    @Test
    void req11_1_manualMaskIsOwnerOnly() throws Exception {
        String owner = newToken();
        String other = newToken();
        Up u = upload(owner, ResumePdfs.resume(""));
        String body = add(owner, u, box(1, 0.4, 0.75, 0.2, 0.1)).andReturn().getResponse().getContentAsString();
        int id = JsonPath.read(body, "$.preview.manualMasks[0].id");
        add(other, u, box(1, 0.1, 0.8, 0.2, 0.1)).andExpect(status().isNotFound());
        mvc.perform(delete(u.base() + "/manual-masks/" + id).header("X-Anon-Token", other))
                .andExpect(status().isNotFound());
        mvc.perform(post(u.base() + "/manual-masks").contentType(MediaType.APPLICATION_JSON)
                .content(box(1, 0.1, 0.8, 0.2, 0.1))).andExpect(status().isUnauthorized());
        mvc.perform(get(u.base()).header("X-Anon-Token", owner))
                .andExpect(jsonPath("$.preview.manualMasks.length()").value(1));
    }
}
