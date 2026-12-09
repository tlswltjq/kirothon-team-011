package dev.kirothon.resume.review;

import dev.kirothon.resume.review.ReviewViews.ReviewRequest;
import dev.kirothon.resume.review.ReviewViews.ReviewTargetView;
import dev.kirothon.resume.security.AnonTokenFilter;
import dev.kirothon.resume.user.AnonUser;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 평가자용 /api/review-queue, /api/versions/**. 응답에 이력서 원문·제목·id·닉네임이 없다. */
@RestController
public class ReviewController {
    private final ReviewService service;
    private final PrivacyFlagLimiter flagLimiter;

    public ReviewController(ReviewService service, PrivacyFlagLimiter flagLimiter) {
        this.service = service;
        this.flagLimiter = flagLimiter;
    }

    @GetMapping("/api/review-queue/next")
    public ResponseEntity<ReviewTargetView> next(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                                 @RequestParam(value = "skip", required = false) String skip,
                                                 @RequestParam(value = "resume", required = false) String resume) {
        return service.next(user.getId(), parseList(skip), parse(resume))
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    public record QueuePolicy(String mode) {
    }

    /** 노출 방식(uniform: 균등 무작위, fair: 평가 적은 이력서·평가를 써 준 사람 우선). 화면 안내용. */
    @GetMapping("/api/review-queue/policy")
    public QueuePolicy policy() {
        return new QueuePolicy(service.queueMode());
    }

    /** 내가 남긴 평가(최신 50개)와 핀 반영 수. */
    @GetMapping("/api/my/reviews")
    public java.util.List<ReviewViews.GivenReview> given(
            @RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user) {
        return service.givenReviews(user.getId());
    }

    @GetMapping(value = "/api/versions/{versionId}/pages/{p}", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> page(@PathVariable UUID versionId, @PathVariable int p) {
        byte[] png = service.publishedPage(versionId, p);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore()).body(png);
    }

    @PostMapping("/api/versions/{versionId}/reviews")
    public ResponseEntity<Void> submit(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                       @PathVariable UUID versionId, @RequestBody ReviewRequest request) {
        service.submit(user.getId(), versionId, request);
        return ResponseEntity.status(201).build();
    }

    public record PrivacyFlagRequest(Double page) {
    }

    /** 가려지지 않은 개인정보가 보인다고 알린다(요구사항 35). 내용은 받지 않고 쪽 번호만 받는다. */
    @PostMapping("/api/versions/{versionId}/privacy-flag")
    public ResponseEntity<Void> privacyFlag(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                            @PathVariable UUID versionId,
                                            @RequestBody(required = false) PrivacyFlagRequest request,
                                            jakarta.servlet.http.HttpServletRequest http) {
        String address = http.getRemoteAddr();
        service.flagPrivacy(user.getId(), versionId, request == null ? null : request.page(), () -> {
            if (!flagLimiter.tryAcquire(user.getId(), address)) {
                throw new dev.kirothon.resume.web.ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,
                        "PRIVACY_FLAG_RATE_LIMITED", "알림을 너무 자주 보냈어요. 잠시 뒤에 다시 시도해 주세요.");
            }
        });
        return ResponseEntity.noContent().build();
    }

    static final int MAX_SKIPS = 20;

    /** 쉼표로 나눈 skip 목록. 형식이 틀린 값은 버리고 앞에서부터 MAX_SKIPS개만 본다. */
    private static java.util.List<UUID> parseList(String skip) {
        java.util.List<UUID> out = new java.util.ArrayList<>();
        if (skip == null) {
            return out;
        }
        for (String part : skip.split(",", MAX_SKIPS + 1)) {
            UUID id = parse(part);
            if (id != null && !out.contains(id) && out.size() < MAX_SKIPS) {
                out.add(id);
            }
        }
        return out;
    }

    /** 형식이 틀린 skip·resume은 없는 것으로 본다. */
    private static UUID parse(String skip) {
        if (skip == null || skip.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(skip.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
