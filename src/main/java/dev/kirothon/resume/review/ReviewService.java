package dev.kirothon.resume.review;

import dev.kirothon.resume.resume.PageImage;
import dev.kirothon.resume.resume.PageImageRepository;
import dev.kirothon.resume.resume.Resume;
import dev.kirothon.resume.resume.ResumeRepository;
import dev.kirothon.resume.resume.ResumeVersion;
import dev.kirothon.resume.resume.ResumeVersionRepository;
import dev.kirothon.resume.review.ReviewViews.OwnerReviewView;
import dev.kirothon.resume.review.ReviewViews.PinRequest;
import dev.kirothon.resume.review.ReviewViews.PinView;
import dev.kirothon.resume.review.ReviewViews.ReviewRequest;
import dev.kirothon.resume.review.ReviewViews.ReviewTargetView;
import dev.kirothon.resume.web.ApiException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 무작위 평가 대상, 평가 제출, 주인용 평가 조회(요구사항 6~9, 11). */
@Service
public class ReviewService {
    static final int MAX_PINS = 50;
    /** fair 모드에서 평가를 써 준 횟수로 얻는 우선순위 상한. */
    static final int MAX_CREDIT = 3;
    public static final String MODE_UNIFORM = "uniform";
    public static final String MODE_FAIR = "fair";

    private final ReviewRepository reviews;
    private final AnnotationRepository annotations;
    private final ResumeRepository resumes;
    private final ResumeVersionRepository versions;
    private final PageImageRepository images;
    private final RandomPicker picker;
    private final TransactionTemplate tx;
    static final int MIN_DISTINCT_SUMMARY_CHARS = 5;

    private final String queueMode;
    private final int maxPerHour;
    private final dev.kirothon.resume.user.AnonUserRepository users;

    public ReviewService(ReviewRepository reviews, AnnotationRepository annotations, ResumeRepository resumes,
                         ResumeVersionRepository versions, PageImageRepository images, RandomPicker picker,
                         PlatformTransactionManager txManager,
                         dev.kirothon.resume.user.AnonUserRepository users,
                         @Value("${app.review-queue.mode:uniform}") String queueMode,
                         @Value("${app.review.max-per-hour:30}") int maxPerHour) {
        if (maxPerHour < 1) {
            throw new IllegalArgumentException("app.review.max-per-hour must be at least 1");
        }
        this.maxPerHour = maxPerHour;
        this.users = users;
        String mode = queueMode == null ? "" : queueMode.strip().toLowerCase(java.util.Locale.ROOT);
        if (!mode.equals(MODE_UNIFORM) && !mode.equals(MODE_FAIR)) {
            throw new IllegalArgumentException("app.review-queue.mode must be uniform or fair");
        }
        this.queueMode = mode;
        this.reviews = reviews;
        this.annotations = annotations;
        this.resumes = resumes;
        this.versions = versions;
        this.images = images;
        this.picker = picker;
        this.tx = new TransactionTemplate(txManager);
    }

    // ---------- 무작위 평가 대상 (6) ----------

    public Optional<ReviewTargetView> next(UUID me, UUID skip) {
        return next(me, skip, null);
    }

    /**
     * resume: 쓰던 평가를 이어 쓰려는 버전(요구사항 26). 아직 내 후보이면 그 버전을 그대로 돌려주고,
     * 아니면(평가함, 내려감, 멈춤, 내 것) 평소대로 고른다. 후보가 아닌 버전의 존재 여부는 드러나지 않는다.
     */
    public Optional<ReviewTargetView> next(UUID me, UUID skip, UUID resume) {
        return next(me, skip == null ? List.of() : List.of(skip), resume);
    }

    /**
     * skips: 이번 방문에서 건너뛴 버전들(가장 최근 것이 맨 앞). 남는 후보가 있으면 모두 빼고, 없으면(전부 건너뜀)
     * 방금 건너뛴 것 하나만 빼서 같은 이력서가 바로 다시 나오지 않게 한다.
     */
    public Optional<ReviewTargetView> next(UUID me, List<UUID> skips, UUID resume) {
        UUID skip = skips.isEmpty() ? null : skips.get(0);
        List<UUID> candidates = new ArrayList<>(reviews.candidateVersionIds(me));
        int total = candidates.size();
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        if (resume != null && candidates.contains(resume)) {
            return Optional.of(target(resume, total));
        }
        List<UUID> remaining = new ArrayList<>(candidates);
        remaining.removeAll(skips);
        if (!remaining.isEmpty()) {
            candidates = remaining;
        } else if (skip != null && candidates.size() >= 2) {
            candidates.remove(skip);
        }
        if (MODE_FAIR.equals(queueMode)) {
            candidates = fairFront(candidates);
        }
        return Optional.of(target(candidates.get(picker.pick(candidates.size())), total));
    }

    /** total: 지금 이 사용자가 평가할 수 있는 버전 수(이 버전 포함, 요구사항 6.8). */
    private ReviewTargetView target(UUID chosen, int total) {
        ResumeVersion v = versions.findById(chosen).orElseThrow(ApiException::notFound);
        Resume r = resumes.findById(v.getResumeId()).orElseThrow(ApiException::notFound);
        return new ReviewTargetView(v.getId(), v.getVersionNo(), r.getTargetRole(), v.getPageCount(), r.getReviewFocus(), total);
    }

    public String queueMode() {
        return queueMode;
    }

    /**
     * fair 모드(요구사항 15): 후보마다 우선순위 = 받은 평가 수 - min(주인이 남에게 써 준 평가 수, 3)를 구해
     * 값이 가장 작은 후보들만 남긴다(순서 유지). 그 안에서는 균등 무작위다.
     * 평가를 한 번도 하지 않은 사람의 이력서도 후보에서 빠지지 않고, 앞선 후보를 평가하고 나면 차례가 온다.
     */
    private List<UUID> fairFront(List<UUID> candidates) {
        Map<UUID, Long> received = new java.util.HashMap<>();
        for (Object[] row : reviews.countsByVersions(candidates)) {
            received.put((UUID) row[0], (Long) row[1]);
        }
        Map<UUID, UUID> ownerOf = new java.util.HashMap<>();
        for (Object[] row : reviews.ownersByVersions(candidates)) {
            ownerOf.put((UUID) row[0], (UUID) row[1]);
        }
        Map<UUID, Long> given = new java.util.HashMap<>();
        List<UUID> owners = ownerOf.values().stream().distinct().toList();
        if (!owners.isEmpty()) {
            for (Object[] row : reviews.givenCounts(owners)) {
                given.put((UUID) row[0], (Long) row[1]);
            }
        }
        Map<UUID, Long> priority = new java.util.HashMap<>();
        long best = Long.MAX_VALUE;
        for (UUID id : candidates) {
            long credit = Math.min(MAX_CREDIT, given.getOrDefault(ownerOf.get(id), 0L));
            long p = received.getOrDefault(id, 0L) - credit;
            priority.put(id, p);
            best = Math.min(best, p);
        }
        long front = best;
        return candidates.stream().filter(id -> priority.get(id) == front).toList();
    }

    /** 게시된 마스킹 PNG만. 초안·없는 버전·없는 페이지는 404(11.5). */
    public byte[] publishedPage(UUID versionId, int page) {
        ResumeVersion v = published(versionId);
        return images.findByVersionIdAndPageNo(v.getId(), page).map(PageImage::getPng)
                .orElseThrow(ApiException::notFound);
    }

    // ---------- 평가 제출 (7, 8) ----------

    public void submit(UUID reviewerId, UUID versionId, ReviewRequest req) {
        if (req == null) {
            throw validation(Map.of("body", "요청 본문이 필요합니다."));
        }
        // 대상 상태(404)와 소유자(403)를 입력 검증(400)보다 먼저 확인한다(8.8).
        ResumeVersion v = published(versionId);
        Resume owner = resumes.findById(v.getResumeId()).orElseThrow(ApiException::notFound);
        if (owner.getOwnerId().equals(reviewerId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SELF_REVIEW", "자기 이력서는 평가할 수 없습니다.");
        }
        List<PinRequest> pins = req.pins() == null ? List.of() : req.pins();
        Map<String, String> errors = new LinkedHashMap<>();
        Integer score = integral(req.totalScore(), 1, 5);
        if (score == null) {
            errors.put("totalScore", "총점은 1~5 정수여야 합니다.");
        }
        String summary = req.summary() == null ? "" : req.summary().strip();
        if (summary.length() < 20 || summary.length() > 1000) {
            errors.put("summary", "총평은 앞뒤 공백을 뺀 20~1000자여야 합니다.");
        } else if (summary.replaceAll("\\s", "").codePoints().distinct().count() < MIN_DISTINCT_SUMMARY_CHARS) {
            // 같은 글자만 되풀이한 총평(예: "ㅋㅋㅋㅋ…")은 길이만 채운 것이라 받지 않는다(요구사항 31).
            errors.put("summary", "총평을 조금 더 구체적으로 적어 주세요. 같은 글자만 되풀이할 수는 없어요.");
        } else if (dev.kirothon.resume.pdf.MaskRegionFinder.containsDirectContact(summary)) {
            // 평가는 익명으로 오간다(요구사항 36): 연락처와 링크는 받지 않는다.
            errors.put("summary", CONTACT_MESSAGE);
        }
        if (pins.size() > MAX_PINS) {
            errors.put("pins", "핀은 " + MAX_PINS + "개까지 가능합니다.");
        }
        validatePins(pins, errors);
        if (!errors.isEmpty()) {
            throw validation(errors);
        }

        for (int i = 0; i < pins.size(); i++) {
            if (pins.get(i).page().intValue() > v.getPageCount()) {
                errors.put("pins[" + i + "].page", "페이지 번호는 1~" + v.getPageCount() + " 범위여야 합니다.");
            }
        }
        if (!errors.isEmpty()) {
            throw validation(errors);
        }
        if (reviews.existsByVersionIdAndReviewerId(versionId, reviewerId)) {
            throw duplicate();
        }
        try {
            tx.executeWithoutResult(status -> {
                // 도배 방지(요구사항 21): 평가자 행을 잠가 같은 사용자의 제출을 하나씩 처리하고, 잠근 뒤에 센다.
                users.findByIdForUpdate(reviewerId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                        "UNAUTHENTICATED", "익명 토큰이 없거나 올바르지 않습니다."));
                if (reviews.countByReviewerIdAndCreatedAtAfter(reviewerId,
                        java.time.Instant.now().minus(java.time.Duration.ofHours(1))) >= maxPerHour) {
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "REVIEW_RATE_LIMITED",
                            "한 시간에 남길 수 있는 평가 수를 넘었습니다. 잠시 뒤 다시 시도해 주세요.");
                }
                // 이력서 삭제(purge)와 직렬화: 잠근 뒤에도 버전이 게시 상태로 남아 있을 때만 저장한다.
                resumes.findByIdForUpdate(owner.getId()).orElseThrow(ApiException::notFound);
                published(versionId);
                Review review = new Review(versionId, reviewerId, score, summary);
                reviews.saveAndFlush(review);
                List<Annotation> rows = new ArrayList<>();
                for (int i = 0; i < pins.size(); i++) {
                    PinRequest p = pins.get(i);
                    Annotation row = new Annotation(review.getId(), i + 1, p.page().intValue(), p.x(), p.y(),
                            p.comment().strip());
                    row.setCategory(p.category() == null || p.category().isBlank() ? null : p.category().strip());
                    rows.add(row);
                }
                annotations.saveAll(rows);
                annotations.flush();
            });
        } catch (DataIntegrityViolationException e) {
            // (version_id, reviewer_id) 유일 제약 위반 = 동시 중복 제출(8.5). 롤백되어 행이 남지 않는다.
            throw duplicate();
        }
    }

    /** 핀 분류(요구사항 38): 내용, 표현, 형식, 오탈자. */
    static final java.util.Set<String> PIN_CATEGORIES = java.util.Set.of("CONTENT", "WORDING", "FORMAT", "TYPO");

    static final String CONTACT_MESSAGE = "평가에는 이메일·전화번호·링크를 적을 수 없어요. 평가는 익명으로 주고받아요.";

    private static void validatePins(List<PinRequest> pins, Map<String, String> errors) {
        for (int i = 0; i < pins.size(); i++) {
            PinRequest p = pins.get(i);
            String at = "pins[" + i + "]";
            if (p == null) {
                errors.put(at, "핀 값이 필요합니다.");
                continue;
            }
            if (integral(p.page(), 1, Integer.MAX_VALUE) == null) {
                errors.put(at + ".page", "페이지 번호는 1 이상의 정수여야 합니다.");
            }
            if (!unit(p.x())) {
                errors.put(at + ".x", "x는 0 이상 1 이하의 숫자여야 합니다.");
            }
            if (!unit(p.y())) {
                errors.put(at + ".y", "y는 0 이상 1 이하의 숫자여야 합니다.");
            }
            String c = p.comment() == null ? "" : p.comment().strip();
            if (c.isEmpty() || c.length() > 500) {
                errors.put(at + ".comment", "코멘트는 앞뒤 공백을 뺀 1~500자여야 합니다.");
            } else if (dev.kirothon.resume.pdf.MaskRegionFinder.containsDirectContact(c)) {
                errors.put(at + ".comment", CONTACT_MESSAGE);
            }
            if (p.category() != null && !p.category().isBlank() && !PIN_CATEGORIES.contains(p.category().strip())) {
                errors.put(at + ".category", "분류는 CONTENT, WORDING, FORMAT, TYPO 중 하나여야 합니다.");
            }
        }
    }

    private static boolean unit(Double d) {
        return d != null && !d.isNaN() && !d.isInfinite() && d >= 0.0 && d <= 1.0;
    }

    private static Integer integral(Double d, int min, int max) {
        if (d == null || d.isNaN() || d.isInfinite() || d != Math.rint(d) || d < min || d > max) {
            return null;
        }
        return d.intValue();
    }

    private static ApiException validation(Map<String, String> errors) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "입력값이 올바르지 않습니다.", errors, null);
    }

    private static ApiException duplicate() {
        return new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REVIEW", "이미 평가한 이력서입니다.");
    }

    /**
     * 가려지지 않은 개인정보가 보인다는 알림(요구사항 35). 버전마다 처음 한 번만 기록하고 그 자리에서 평가 받기를
     * 멈춘다. 이미 알림이 있던 버전도 같은 응답을 주어, 알림 여부가 평가자에게 드러나지 않는다.
     */
    public void flagPrivacy(UUID reviewerId, UUID versionId, Double page, Runnable beforeRecord) {
        ResumeVersion v = published(versionId);
        Resume owner = resumes.findById(v.getResumeId()).orElseThrow(ApiException::notFound);
        if (owner.getOwnerId().equals(reviewerId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SELF_REVIEW", "자기 이력서에는 알릴 수 없습니다.");
        }
        Integer p = null;
        if (page != null) {
            p = integral(page, 1, v.getPageCount());
            if (p == null) {
                throw validation(Map.of("page", "쪽 번호가 올바르지 않습니다."));
            }
        }
        // 상한은 받을 수 있는 알림에만 쓴다(없는 버전·틀린 값으로 횟수가 줄지 않게).
        beforeRecord.run();
        java.time.Instant now = java.time.Instant.now();
        if (versions.markPrivacyFlag(v.getId(), now, p) == 0) {
            versions.renotifyPrivacyFlag(v.getId(), now, p);
        }
    }

    private ResumeVersion published(UUID versionId) {
        ResumeVersion v = versions.findById(versionId).orElseThrow(ApiException::notFound);
        // 주인이 평가 받기를 멈춘 버전은 평가자에게 없는 것과 같다(요구사항 24).
        if (!v.isPublished() || v.isPaused()) {
            throw ApiException.notFound();
        }
        return v;
    }

    // ---------- 주인용 조회 (9) ----------

    /** 최신순. 라벨은 버전 안 제출 순서(1..). 평가자 식별 정보는 읽지 않는다. */
    public List<OwnerReviewView> ownerReviews(UUID ownerId, UUID resumeId, int no) {
        Resume r = resumes.findByIdAndOwnerId(resumeId, ownerId).orElseThrow(ApiException::notFound);
        ResumeVersion v = versions.findByResumeIdAndVersionNo(r.getId(), no).orElseThrow(ApiException::notFound);
        // 목록을 연 시각을 남긴다(요구사항 23). 제출은 이력서 행을 잠근 채 작성 시각을 찍으므로, 같은 잠금 안에서
        // 시각을 재고 읽으면 그 시각 이전의 평가는 모두 이 목록에 들어 있다(놓치는 평가가 없다).
        List<Review> ordered = tx.execute(status -> {
            resumes.findByIdForUpdate(r.getId()).orElseThrow(ApiException::notFound);
            java.time.Instant seenAt = java.time.Instant.now();
            List<Review> rows = reviews.findByVersionIdOrderByCreatedAtAscIdAsc(v.getId());
            versions.markReviewsSeen(v.getId(), seenAt);
            return rows;
        });
        if (ordered.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<PinView>> pinsByReview = annotations
                .findByReviewIdInOrderByReviewIdAscSeqAsc(ordered.stream().map(Review::getId).toList()).stream()
                .collect(Collectors.groupingBy(Annotation::getReviewId, LinkedHashMap::new,
                        Collectors.mapping(a -> new PinView(a.getSeq(), a.getPageNo(), a.getX(), a.getY(),
                                a.getComment(), a.isResolved(), a.getCategory()), Collectors.toList())));
        List<OwnerReviewView> out = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            Review rv = ordered.get(i);
            out.add(new OwnerReviewView(i + 1, rv.getTotalScore(), rv.getSummary(), rv.getCreatedAt(),
                    rv.isSample(), rv.isHidden(), rv.isThanked(), pinsByReview.getOrDefault(rv.getId(), List.of())));
        }
        Collections.reverse(out);
        return out;
    }

    /** 주인이 핀을 '반영함'으로 표시하거나 푼다(요구사항 18). 라벨은 버전 안 제출 순서(1..). */
    public void resolvePin(UUID ownerId, UUID resumeId, int no, int reviewerLabel, int seq, Boolean resolved) {
        Resume r = resumes.findByIdAndOwnerId(resumeId, ownerId).orElseThrow(ApiException::notFound);
        ResumeVersion v = versions.findByResumeIdAndVersionNo(r.getId(), no).orElseThrow(ApiException::notFound);
        if (resolved == null) {
            throw validation(Map.of("resolved", "resolved는 true 또는 false여야 합니다."));
        }
        List<Review> ordered = reviews.findByVersionIdOrderByCreatedAtAscIdAsc(v.getId());
        if (reviewerLabel < 1 || reviewerLabel > ordered.size()) {
            throw ApiException.notFound();
        }
        UUID reviewId = ordered.get(reviewerLabel - 1).getId();
        if (annotations.markResolved(reviewId, seq, resolved ? java.time.Instant.now() : null) != 1) {
            throw ApiException.notFound();
        }
    }

    /**
     * 주인이 평가 하나를 숨기거나 다시 보인다(요구사항 19). 숨긴 평가는 평균·평가 수에서 빠지지만 지워지지는 않고,
     * 평가자의 중복 제출 금지와 fair 노출 계산에는 그대로 남는다(숨겨서 노출을 늘릴 수 없다).
     */
    public void hideReview(UUID ownerId, UUID resumeId, int no, int reviewerLabel, Boolean hidden) {
        Resume r = resumes.findByIdAndOwnerId(resumeId, ownerId).orElseThrow(ApiException::notFound);
        ResumeVersion v = versions.findByResumeIdAndVersionNo(r.getId(), no).orElseThrow(ApiException::notFound);
        if (hidden == null) {
            throw validation(Map.of("hidden", "hidden은 true 또는 false여야 합니다."));
        }
        List<Review> ordered = reviews.findByVersionIdOrderByCreatedAtAscIdAsc(v.getId());
        if (reviewerLabel < 1 || reviewerLabel > ordered.size()) {
            throw ApiException.notFound();
        }
        reviews.markHidden(ordered.get(reviewerLabel - 1).getId(), hidden ? java.time.Instant.now() : null);
    }

    /**
     * 내가 남긴 평가와, 그 핀 중 주인이 '반영했어요'로 표시한 수(요구사항 20). 평가자에게 돌아가는 유일한 신호다.
     * 어느 이력서였는지, 주인이 누구인지, 평가가 숨겨졌는지는 알려 주지 않는다.
     */
    public List<ReviewViews.GivenReview> givenReviews(UUID reviewerId) {
        List<Review> mine = reviews.findTop50ByReviewerIdOrderByCreatedAtDescIdDesc(reviewerId);
        if (mine.isEmpty()) {
            return List.of();
        }
        Map<UUID, int[]> counts = new java.util.HashMap<>();
        for (Annotation a : annotations.findByReviewIdInOrderByReviewIdAscSeqAsc(
                mine.stream().map(Review::getId).toList())) {
            int[] c = counts.computeIfAbsent(a.getReviewId(), k -> new int[2]);
            c[0]++;
            if (a.isResolved()) {
                c[1]++;
            }
        }
        return mine.stream().map(rv -> {
            int[] c = counts.getOrDefault(rv.getId(), new int[2]);
            return new ReviewViews.GivenReview(rv.getCreatedAt(), rv.getTotalScore(), rv.getSummary(), c[0], c[1],
                    rv.isThanked() && !rv.isHidden());
        }).toList();
    }

    /** 내 이력서들에 새로 온 평가 수(요구사항 23). 상단 메뉴 표시용. */
    public int newReviewCount(UUID ownerId) {
        int n = 0;
        for (Object[] row : reviews.newCountsByOwner(ownerId)) {
            n += ((Number) row[2]).intValue();
        }
        return n;
    }

    /**
     * 주인이 평가에 '도움이 됐어요'를 표시하거나 푼다(요구사항 27). 평가자에게 돌아가는 감사 표시다.
     * 숨긴 평가의 표시는 평가자에게 전하지 않는다.
     */
    public void thankReview(UUID ownerId, UUID resumeId, int no, int reviewerLabel, Boolean thanked) {
        Resume r = resumes.findByIdAndOwnerId(resumeId, ownerId).orElseThrow(ApiException::notFound);
        ResumeVersion v = versions.findByResumeIdAndVersionNo(r.getId(), no).orElseThrow(ApiException::notFound);
        if (thanked == null) {
            throw validation(Map.of("thanked", "thanked는 true 또는 false여야 합니다."));
        }
        List<Review> ordered = reviews.findByVersionIdOrderByCreatedAtAscIdAsc(v.getId());
        if (reviewerLabel < 1 || reviewerLabel > ordered.size()) {
            throw ApiException.notFound();
        }
        reviews.markThanked(ordered.get(reviewerLabel - 1).getId(), thanked ? java.time.Instant.now() : null);
    }
}
