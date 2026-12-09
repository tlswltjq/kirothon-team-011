package dev.kirothon.resume.resume;

import dev.kirothon.resume.resume.ResumeViews.ManualMaskRequest;
import dev.kirothon.resume.resume.ResumeViews.OwnerVersionView;
import dev.kirothon.resume.resume.ResumeViews.PublishRequest;
import dev.kirothon.resume.resume.ResumeViews.PublishResponse;
import dev.kirothon.resume.resume.ResumeViews.ResumeDetail;
import dev.kirothon.resume.resume.ResumeViews.ResumeSummary;
import dev.kirothon.resume.resume.ResumeViews.TermsRequest;
import dev.kirothon.resume.resume.ResumeViews.UploadResponse;
import dev.kirothon.resume.resume.ResumeViews.VersionDiff;
import dev.kirothon.resume.security.AnonTokenFilter;
import dev.kirothon.resume.user.AnonUser;
import dev.kirothon.resume.web.ApiException;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 주인 전용 /api/my/** (작업 5·6, 8의 목록 경로). 남의 이력서는 항상 404. */
@RestController
@RequestMapping("/api/my/resumes")
public class MyResumeController {
    private final ResumeService service;
    private final UploadLimiter uploads;

    public MyResumeController(ResumeService service, UploadLimiter uploads) {
        this.service = service;
        this.uploads = uploads;
    }

    /** 업로드 상한(요구사항 41): 파일을 읽고 렌더링하기 전에 확인한다. */
    private void checkUploadLimit(AnonUser user, jakarta.servlet.http.HttpServletRequest http) {
        if (!uploads.tryAcquire(user.getId(), http.getRemoteAddr())) {
            throw new dev.kirothon.resume.web.ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,
                    "UPLOAD_RATE_LIMITED", "이력서를 너무 자주 올렸어요. 잠시 뒤에 다시 시도해 주세요.");
        }
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> create(
            @RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "targetRole", required = false) String targetRole,
            @RequestParam(value = "file", required = false) MultipartFile file,
            jakarta.servlet.http.HttpServletRequest http) {
        checkUploadLimit(user, http);
        return ResponseEntity.status(201).body(service.createResume(user.getId(), title, targetRole, bytes(file)));
    }

    @GetMapping
    public List<ResumeSummary> list(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user) {
        return service.list(user.getId());
    }

    @GetMapping("/{resumeId}")
    public ResumeDetail detail(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                               @PathVariable UUID resumeId) {
        return service.detail(user.getId(), resumeId);
    }

    /** 이력서와 딸린 버전·이미지·받은 평가를 모두 지운다. 되돌릴 수 없다. */
    @DeleteMapping("/{resumeId}")
    public ResponseEntity<Void> delete(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                       @PathVariable UUID resumeId) {
        service.deleteResume(user.getId(), resumeId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/{resumeId}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> addVersion(
            @RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
            @PathVariable UUID resumeId,
            @RequestParam(value = "file", required = false) MultipartFile file,
            jakarta.servlet.http.HttpServletRequest http) {
        checkUploadLimit(user, http);
        return ResponseEntity.status(201).body(service.addVersion(user.getId(), resumeId, bytes(file)));
    }

    @GetMapping("/{resumeId}/versions/{no}")
    public OwnerVersionView version(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                    @PathVariable UUID resumeId, @PathVariable int no) {
        return service.getVersion(user.getId(), resumeId, no);
    }

    @GetMapping(value = "/{resumeId}/versions/{no}/pages/{p}", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> page(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                       @PathVariable UUID resumeId, @PathVariable int no, @PathVariable int p) {
        byte[] png = service.getPagePng(user.getId(), resumeId, no, p);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore()).body(png);
    }

    /** 변경 비교(요구사항 10). 원문 줄이 들어 있으므로 저장하지 않게 한다. */
    @GetMapping("/{resumeId}/versions/{no}/diff")
    public ResponseEntity<VersionDiff> diff(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                            @PathVariable UUID resumeId, @PathVariable int no) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.diff(user.getId(), resumeId, no));
    }

    @PutMapping("/{resumeId}/versions/{no}/mask-terms")
    public OwnerVersionView maskTerms(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                      @PathVariable UUID resumeId, @PathVariable int no,
                                      @RequestBody TermsRequest request) {
        return service.replaceTerms(user.getId(), resumeId, no, request.terms());
    }

    /** 수동 박스 마스킹 추가(13.1). 좌표는 페이지에 대한 비율. */
    @PostMapping("/{resumeId}/versions/{no}/manual-masks")
    public OwnerVersionView addManualMask(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                          @PathVariable UUID resumeId, @PathVariable int no,
                                          @RequestBody ManualMaskRequest request) {
        return service.addManualMask(user.getId(), resumeId, no, request);
    }

    @DeleteMapping("/{resumeId}/versions/{no}/manual-masks/{maskId}")
    public OwnerVersionView deleteManualMask(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                             @PathVariable UUID resumeId, @PathVariable int no,
                                             @PathVariable long maskId) {
        return service.deleteManualMask(user.getId(), resumeId, no, maskId);
    }

    @PostMapping("/{resumeId}/versions/{no}/publish")
    public PublishResponse publish(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                   @PathVariable UUID resumeId, @PathVariable int no,
                                   @RequestBody PublishRequest request) {
        return service.publish(user.getId(), resumeId, no, request.previewHash(), request.confirmed());
    }

    private static byte[] bytes(MultipartFile file) {
        if (file == null) {
            throw ApiException.validation("file", "PDF 파일을 선택하세요.");
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw ApiException.validation("file", "파일을 읽을 수 없습니다.");
        }
    }

    /** 평가 받기 멈춤·다시 받기. 주인 전용, 남의 이력서는 404. */
    @PutMapping("/{resumeId}/versions/{no}/paused")
    public ResponseEntity<Void> pause(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                      @PathVariable UUID resumeId, @PathVariable int no,
                                      @RequestBody ResumeViews.PauseRequest request) {
        service.setPaused(user.getId(), resumeId, no, request == null ? null : request.paused());
        return ResponseEntity.noContent().build();
    }

    /** 제목·지원 직무 고치기. 주인 전용, 남의 이력서는 404. */
    @PutMapping("/{resumeId}")
    public ResponseEntity<Void> updateMeta(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                           @PathVariable UUID resumeId,
                                           @RequestBody ResumeViews.MetaRequest request) {
        service.updateMeta(user.getId(), resumeId, request == null ? null : request.title(),
                request == null ? null : request.targetRole(),
                request == null ? null : request.reviewFocus());
        return ResponseEntity.noContent().build();
    }
}
