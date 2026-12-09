package dev.kirothon.resume.review;

import dev.kirothon.resume.review.ReviewViews.OwnerReviewView;
import dev.kirothon.resume.security.AnonTokenFilter;
import dev.kirothon.resume.user.AnonUser;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

/** 주인 전용 평가·핀 목록. 남의 이력서는 404(11.1). */
@RestController
public class OwnerReviewController {
    private final ReviewService service;

    public OwnerReviewController(ReviewService service) {
        this.service = service;
    }

    @GetMapping("/api/my/resumes/{resumeId}/versions/{no}/reviews")
    public ResponseEntity<List<OwnerReviewView>> reviews(
            @RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
            @PathVariable UUID resumeId, @PathVariable int no) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.ownerReviews(user.getId(), resumeId, no));
    }

    /** 핀을 '반영했어요'로 표시하거나 푼다. 주인 전용, 남의 이력서는 404. */
    @PutMapping("/api/my/resumes/{resumeId}/versions/{no}/pins/{label}/{seq}")
    public ResponseEntity<Void> resolve(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                        @PathVariable UUID resumeId, @PathVariable int no,
                                        @PathVariable int label, @PathVariable int seq,
                                        @RequestBody ReviewViews.ResolveRequest request) {
        service.resolvePin(user.getId(), resumeId, no, label, seq, request == null ? null : request.resolved());
        return ResponseEntity.noContent().build();
    }

    /** 평가 숨기기·다시 보기. 주인 전용, 남의 이력서는 404. */
    @PutMapping("/api/my/resumes/{resumeId}/versions/{no}/reviews/{label}/hidden")
    public ResponseEntity<Void> hide(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                     @PathVariable UUID resumeId, @PathVariable int no, @PathVariable int label,
                                     @RequestBody ReviewViews.HideRequest request) {
        service.hideReview(user.getId(), resumeId, no, label, request == null ? null : request.hidden());
        return ResponseEntity.noContent().build();
    }

    public record NewReviewCount(int count) {
    }

    /** 내 이력서들에 새로 온 평가 수. */
    @GetMapping("/api/my/new-review-count")
    public NewReviewCount newReviewCount(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user) {
        return new NewReviewCount(service.newReviewCount(user.getId()));
    }

    /** '도움이 됐어요' 표시. 주인 전용, 남의 이력서는 404. */
    @PutMapping("/api/my/resumes/{resumeId}/versions/{no}/reviews/{label}/thanks")
    public ResponseEntity<Void> thank(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user,
                                      @PathVariable UUID resumeId, @PathVariable int no, @PathVariable int label,
                                      @RequestBody ReviewViews.ThanksRequest request) {
        service.thankReview(user.getId(), resumeId, no, label, request == null ? null : request.thanked());
        return ResponseEntity.noContent().build();
    }
}
