package dev.kirothon.resume.resume;

import dev.kirothon.resume.diff.LineDiff;
import dev.kirothon.resume.pdf.MaskRegionFinder;
import dev.kirothon.resume.pdf.PageRenderer;
import dev.kirothon.resume.pdf.PdfTypes.Box;
import dev.kirothon.resume.pdf.PdfTypes.LineText;
import dev.kirothon.resume.pdf.PdfTypes.MaskRegion;
import dev.kirothon.resume.pdf.PdfTypes.RegionType;
import dev.kirothon.resume.resume.PdfProcessor.Processed;
import dev.kirothon.resume.resume.ResumeViews.DiffLine;
import dev.kirothon.resume.resume.PageImageRepository.PageDims;
import dev.kirothon.resume.resume.ResumeViews.ManualMask;
import dev.kirothon.resume.resume.ResumeViews.ManualMaskRequest;
import dev.kirothon.resume.resume.ResumeViews.OwnerVersionView;
import dev.kirothon.resume.resume.ResumeViews.VersionDiff;
import dev.kirothon.resume.resume.ResumeViews.Preview;
import dev.kirothon.resume.resume.ResumeViews.PublishResponse;
import dev.kirothon.resume.resume.ResumeViews.ResumeDetail;
import dev.kirothon.resume.resume.ResumeViews.ResumeSummary;
import dev.kirothon.resume.resume.ResumeViews.UploadResponse;
import dev.kirothon.resume.resume.ResumeViews.VersionSummary;
import dev.kirothon.resume.review.AnnotationRepository;
import dev.kirothon.resume.review.ReviewRepository;
import dev.kirothon.resume.user.AnonUserRepository;
import dev.kirothon.resume.web.ApiException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 업로드·미리보기·가릴 단어·게시. 무거운 PDF 처리는 DB 트랜잭션 밖에서 하고,
 * 처리가 모두 성공한 뒤에만 한 트랜잭션으로 저장한다(거부 시 아무것도 저장 안 함).
 */
@Service
public class ResumeService {
    static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    static final Duration DRAFT_TTL = Duration.ofHours(24);
    static final String WARNING_TEXT =
            "일부 글자를 읽지 못해 자동 마스킹이 빠질 수 있습니다. 미리보기를 꼼꼼히 확인하세요";
    static final String NO_TEXT_WARNING =
            "글자를 읽을 수 없는 PDF(스캔본)라 자동으로 가리지 못했어요. 가릴 곳을 직접 드래그해서 모두 가리세요";
    static final int MIN_MANUAL_SIDE_PX = 4;
    static final int MAX_MANUAL_PER_PAGE = 50;
    /** 계정당 이력서 수와 이력서당 버전 수의 상한(요구사항 41.4): 한 계정이 쓰는 디스크를 묶는다. */
    static final int MAX_RESUMES_PER_ACCOUNT = 20;
    static final int MAX_VERSIONS_PER_RESUME = 30;
    private static final float EPS = 0.01f;
    private final java.util.concurrent.Semaphore diffSlots = new java.util.concurrent.Semaphore(2);

    private final ResumeRepository resumes;
    private final ResumeVersionRepository versions;
    private final DraftSourceRepository drafts;
    private final MaskTermRepository terms;
    private final MaskRegionRepository regions;
    private final PageImageRepository images;
    private final ReviewRepository reviews;
    private final AnnotationRepository annotations;
    private final AnonUserRepository users;
    private final PdfProcessor processor;
    private final MaskRegionFinder finder;
    private final TransactionTemplate tx;

    public ResumeService(ResumeRepository resumes, ResumeVersionRepository versions, DraftSourceRepository drafts,
                         MaskTermRepository terms, MaskRegionRepository regions, PageImageRepository images,
                         ReviewRepository reviews, AnnotationRepository annotations, AnonUserRepository users,
                         PdfProcessor processor, MaskRegionFinder finder, PlatformTransactionManager txManager) {
        this.annotations = annotations;
        this.users = users;
        this.resumes = resumes;
        this.versions = versions;
        this.drafts = drafts;
        this.terms = terms;
        this.regions = regions;
        this.images = images;
        this.reviews = reviews;
        this.processor = processor;
        this.finder = finder;
        this.tx = new TransactionTemplate(txManager);
    }

    // ---------- 업로드 ----------

    public UploadResponse createResume(UUID ownerId, String title, String targetRole, byte[] pdf) {
        String t = title == null ? "" : title.strip();
        String role = targetRole == null ? "" : targetRole.strip();
        checkMeta(t, role);
        checkFile(pdf);
        // 렌더링 전에 먼저 보고(헛일 방지), 사용자 행을 잠근 뒤에 다시 본다(동시 업로드).
        checkResumeQuota(ownerId);
        Processed p = processor.process(pdf, List.of());
        return tx.execute(status -> {
            // 처리하는 사이 계정이 지워졌으면 주인 없는 이력서를 만들지 않는다.
            users.findByIdForUpdate(ownerId).orElseThrow(ResumeService::accountGone);
            checkResumeQuota(ownerId);
            Resume resume = resumes.save(new Resume(ownerId, t, role));
            ResumeVersion v = new ResumeVersion(resume.getId(), 1);
            storePreview(v, p, pdf);
            return new UploadResponse(resume.getId(), 1, view(v));
        });
    }

    private void checkResumeQuota(UUID ownerId) {
        if (resumes.countByOwnerId(ownerId) >= MAX_RESUMES_PER_ACCOUNT) {
            throw new ApiException(HttpStatus.CONFLICT, "RESUME_LIMIT",
                    "이력서는 " + MAX_RESUMES_PER_ACCOUNT + "개까지 둘 수 있어요. 쓰지 않는 이력서를 지운 뒤 다시 올려 주세요.");
        }
    }

    public UploadResponse addVersion(UUID ownerId, UUID resumeId, byte[] pdf) {
        Resume resume = owned(ownerId, resumeId);
        checkFile(pdf);
        // 동시 업로드로 초안 상태가 바뀌면 새 상태 기준으로 다시 처리한다.
        for (int attempt = 0; attempt < 3; attempt++) {
            ResumeVersion draft = versions.findFirstByResumeIdAndStatus(resume.getId(), ResumeVersion.DRAFT)
                    .orElse(null);
            UUID draftId = draft == null ? null : draft.getId();
            List<String> carried;
            if (draft != null) {
                carried = termList(draft.getId());
            } else {
                ResumeVersion last = lastVersion(resume.getId());
                carried = last == null ? List.of() : termList(last.getId());
            }
            Processed p = processor.process(pdf, carried);
            UploadResponse out = tx.execute(status -> {
                // Resume 행 잠금으로 같은 이력서의 버전 생성·교체를 직렬화하고 초안을 다시 조회한다.
                resumes.findByIdForUpdate(resume.getId()).orElseThrow(ApiException::notFound);
                ResumeVersion cur = versions.findFirstByResumeIdAndStatus(resume.getId(), ResumeVersion.DRAFT)
                        .orElse(null);
                if (!Objects.equals(draftId, cur == null ? null : cur.getId())) {
                    return null;
                }
                ResumeVersion v;
                if (cur != null) {
                    UUID id = cur.getId();
                    v = versions.findByIdForUpdate(id).orElseThrow(ApiException::notFound);
                    if (v.isPublished()) {
                        throw new ApiException(HttpStatus.CONFLICT, "ALREADY_PUBLISHED", "이미 게시된 버전입니다.");
                    }
                    regions.deleteByVersion(id);
                    images.deleteByVersion(id);
                    drafts.deleteByVersion(id);
                    v = versions.findById(id).orElseThrow(ApiException::notFound);
                } else {
                    List<ResumeVersion> all = versions.findByResumeIdOrderByVersionNoAsc(resume.getId());
                    if (all.size() >= MAX_VERSIONS_PER_RESUME) {
                        throw new ApiException(HttpStatus.CONFLICT, "VERSION_LIMIT",
                                "한 이력서에는 버전을 " + MAX_VERSIONS_PER_RESUME + "개까지 둘 수 있어요. 새 이력서로 올려 주세요.");
                    }
                    int next = all.stream().mapToInt(ResumeVersion::getVersionNo).max().orElse(0) + 1;
                    v = new ResumeVersion(resume.getId(), next);
                }
                storePreview(v, p, pdf);
                if (cur == null) {
                    saveTerms(v.getId(), carried);
                }
                return new UploadResponse(resume.getId(), v.getVersionNo(), view(v));
            });
            if (out != null) {
                return out;
            }
        }
        throw new ApiException(HttpStatus.CONFLICT, "CONCURRENT_UPLOAD", "동시에 다른 업로드가 진행 중입니다. 다시 시도하세요.");
    }

    // ---------- 조회 ----------

    public OwnerVersionView getVersion(UUID ownerId, UUID resumeId, int no) {
        return view(ownedVersion(ownerId, resumeId, no));
    }

    public byte[] getPagePng(UUID ownerId, UUID resumeId, int no, int page) {
        ResumeVersion v = ownedVersion(ownerId, resumeId, no);
        return images.findByVersionIdAndPageNo(v.getId(), page).map(PageImage::getPng)
                .orElseThrow(ApiException::notFound);
    }

    public List<ResumeSummary> list(UUID ownerId) {
        List<ResumeSummary> out = new ArrayList<>();
        java.util.Map<UUID, Integer> fresh = new java.util.HashMap<>();
        for (Object[] row : reviews.newCountsByOwner(ownerId)) {
            fresh.merge((UUID) row[0], ((Number) row[2]).intValue(), Integer::sum);
        }
        for (Resume r : resumes.findByOwnerIdOrderByCreatedAtDesc(ownerId)) {
            ResumeVersion last = lastVersion(r.getId());
            out.add(new ResumeSummary(r.getId(), r.getTitle(), r.getTargetRole(),
                    last == null ? 0 : last.getVersionNo(), (int) reviews.countByResume(r.getId()),
                    fresh.getOrDefault(r.getId(), 0)));
        }
        return out;
    }

    public ResumeDetail detail(UUID ownerId, UUID resumeId) {
        Resume r = owned(ownerId, resumeId);
        java.util.Map<Integer, Integer> fresh = new java.util.HashMap<>();
        for (Object[] row : reviews.newCountsByOwner(ownerId)) {
            if (r.getId().equals(row[0])) {
                fresh.put(((Number) row[1]).intValue(), ((Number) row[2]).intValue());
            }
        }
        List<VersionSummary> list = versions.findByResumeIdOrderByVersionNoAsc(r.getId()).stream()
                .map(v -> {
                    BigDecimal avg = reviews.averageScore(v.getId());
                    Object[] pins = annotations.pinCounts(v.getId()).get(0);
                    return new VersionSummary(v.getId(), v.getVersionNo(), v.getStatus(), v.getPublishedAt(),
                            v.getPageCount(), (int) reviews.countByVersion(v.getId()),
                            avg == null ? null : avg.doubleValue(), fresh.getOrDefault(v.getVersionNo(), 0), v.isPaused(),
                            v.isPrivacyFlagOpen(), v.isPrivacyFlagOpen() ? v.getPrivacyFlagPage() : null,
                            ((Number) pins[0]).intValue(), ((Number) pins[1]).intValue());
                })
                .toList();
        return new ResumeDetail(r.getId(), r.getTitle(), r.getTargetRole(), r.getReviewFocus(), list);
    }

    /**
     * 게시한 버전의 평가 받기를 멈추거나 다시 연다(요구사항 24). 멈추면 평가 대상에서 빠지고,
     * 이미 받은 평가와 핀은 그대로 남는다.
     */
    public void setPaused(UUID ownerId, UUID resumeId, int no, Boolean paused) {
        ResumeVersion v = ownedVersion(ownerId, resumeId, no);
        if (paused == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "paused는 true 또는 false여야 합니다.");
        }
        if (!v.isPublished()) {
            throw new ApiException(HttpStatus.CONFLICT, "NOT_PUBLISHED", "게시한 버전만 평가 받기를 멈출 수 있습니다.");
        }
        // 한 트랜잭션에서 확인(ack)을 먼저 하고 멈춤을 푼다. 그 사이에 온 알림은 버전 행 잠금을 기다렸다가
        // 커밋 뒤에 처리되므로, 방금 온 알림이 확인된 것으로 닫히는 일이 없다.
        tx.executeWithoutResult(status -> {
            resumes.findByIdForUpdate(resumeId).orElseThrow(ApiException::notFound);
            if (!paused) {
                // 다시 받기는 개인정보 알림을 확인했다는 뜻이다(요구사항 35.4).
                versions.ackPrivacyFlag(v.getId(), Instant.now());
            }
            versions.markPaused(v.getId(), paused ? Instant.now() : null);
        });
    }

    /** 제목·지원 직무 검증. 지원 직무는 평가자에게 보이므로 연락처 모양을 받지 않는다(2.12). */
    private void checkMeta(String title, String role) {
        if (title.isEmpty() || title.length() > 60) {
            throw ApiException.validation("title", "제목은 1~60자여야 합니다.");
        }
        if (role.isEmpty() || role.length() > 40) {
            throw ApiException.validation("targetRole", "지원 직무는 1~40자여야 합니다.");
        }
        if (MaskRegionFinder.hasHiddenOrLineBreak(role)) {
            throw ApiException.validation("targetRole", "지원 직무에 쓸 수 없는 문자가 있습니다.");
        }
        if (finder.containsContactPattern(role)) {
            throw ApiException.validation("targetRole", "지원 직무에는 이메일·전화번호·URL·주민등록번호·생년월일을 쓸 수 없습니다.");
        }
    }

    /** 제목과 지원 직무를 고친다(요구사항 33). 업로드 때와 같은 검증을 거친다. */
    public void updateMeta(UUID ownerId, UUID resumeId, String title, String targetRole) {
        updateMeta(ownerId, resumeId, title, targetRole, null);
    }

    /**
     * reviewFocus(요구사항 37): null이면 그대로 두고, 빈 값이면 지운다. 평가자에게 보이는 글이라 지원 직무처럼
     * 연락처·주민번호 모양과 줄바꿈을 받지 않는다.
     */
    public void updateMeta(UUID ownerId, UUID resumeId, String title, String targetRole, String reviewFocus) {
        String t = title == null ? "" : title.strip();
        String role = targetRole == null ? "" : targetRole.strip();
        checkMeta(t, role);
        String focus = reviewFocus == null ? null : reviewFocus.strip();
        if (focus != null) {
            if (focus.length() > 100) {
                throw ApiException.validation("reviewFocus", "평가자에게 남길 말은 100자까지 쓸 수 있습니다.");
            }
            if (MaskRegionFinder.hasHiddenOrLineBreak(focus)) {
                throw ApiException.validation("reviewFocus", "평가자에게 남길 말은 한 줄로 써 주세요.");
            }
            if (finder.containsContactPattern(focus)) {
                throw ApiException.validation("reviewFocus",
                        "평가자에게 남길 말에는 이메일·전화번호·URL·주민등록번호·생년월일을 쓸 수 없습니다.");
            }
        }
        tx.executeWithoutResult(status -> {
            owned(ownerId, resumeId);
            Resume r = resumes.findByIdForUpdate(resumeId).orElseThrow(ApiException::notFound);
            r.rename(t, role);
            if (focus != null) {
                r.setReviewFocus(focus);
            }
            resumes.save(r);
        });
    }

    // ---------- 삭제 (16) ----------

    /** 이력서 하나와 그에 딸린 모든 것(버전, 이미지, 가린 위치, 가릴 단어, 초안 원본, 받은 평가와 핀)을 지운다. */
    public void deleteResume(UUID ownerId, UUID resumeId) {
        owned(ownerId, resumeId);
        tx.executeWithoutResult(status -> purge(ownerId, resumeId));
    }

    /** 내 이력서를 모두 지우고 익명 계정도 지운다. 지운 뒤 토큰과 복구 코드는 더 이상 통하지 않는다. */
    public void deleteAccount(UUID ownerId) {
        tx.executeWithoutResult(status -> {
            // 사용자 행을 먼저 잠가 진행 중인 첫 업로드(createResume)와 직렬화한다.
            users.findByIdForUpdate(ownerId);
            for (Resume r : resumes.findByOwnerIdOrderByCreatedAtDesc(ownerId)) {
                purge(ownerId, r.getId());
            }
            users.deleteById(ownerId);
        });
    }

    private void purge(UUID ownerId, UUID resumeId) {
        // 행 잠금으로 같은 이력서의 업로드·게시와 직렬화한다. 그사이 지워졌으면 할 일이 없다.
        Resume r = resumes.findByIdForUpdate(resumeId).orElse(null);
        if (r == null || !r.getOwnerId().equals(ownerId)) {
            return;
        }
        List<UUID> ids = versions.findByResumeIdOrderByVersionNoAsc(resumeId).stream()
                .map(ResumeVersion::getId).toList();
        if (!ids.isEmpty()) {
            // rebuild·publish와 같은 순서(이력서 → 버전)로 잠근 뒤에 딸린 행을 지운다.
            for (UUID id : ids) {
                versions.findByIdForUpdate(id);
            }
            annotations.deleteByVersions(ids);
            reviews.deleteByVersions(ids);
            for (UUID id : ids) {
                regions.deleteByVersion(id);
                images.deleteByVersion(id);
                terms.deleteByVersion(id);
                drafts.deleteByVersion(id);
            }
            versions.deleteAllByIdInBatch(ids);
        }
        resumes.deleteAllByIdInBatch(List.of(resumeId));
    }

    // ---------- 변경 비교 (10) ----------

    /** v(no)와 바로 앞 버전의 추출 텍스트를 줄 단위로 비교한다. 주인 전용, v1은 409. */
    public VersionDiff diff(UUID ownerId, UUID resumeId, int no) {
        ResumeVersion to = ownedVersion(ownerId, resumeId, no);
        ResumeVersion from = versions.findByResumeIdOrderByVersionNoAsc(to.getResumeId()).stream()
                .filter(v -> v.getVersionNo() < no)
                .reduce((first, second) -> second)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "NO_PREVIOUS_VERSION",
                        "비교할 이전 버전이 없습니다."));
        LineDiff.Result r;
        // LCS 표가 수 MB를 쓰므로 동시에 몇 개만 계산한다.
        diffSlots.acquireUninterruptibly();
        try {
            r = LineDiff.diff(from.getExtractedText(), to.getExtractedText());
        } finally {
            diffSlots.release();
        }
        boolean noText = isBlank(from.getExtractedText()) || isBlank(to.getExtractedText());
        return new VersionDiff(from.getVersionNo(), to.getVersionNo(), r.added(), r.removed(), r.kept(), noText,
                r.lines().stream().map(l -> new DiffLine(l.type().name(), l.text())).toList());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    // ---------- 가릴 단어 ----------

    public OwnerVersionView replaceTerms(UUID ownerId, UUID resumeId, int no, List<String> requested) {
        ResumeVersion v = ownedVersion(ownerId, resumeId, no);
        List<String> clean = validateTerms(requested);
        if (v.isPublished()) {
            throw alreadyPublished();
        }
        // 13.4: 단어를 바꿔도 수동 영역은 그대로 둔다.
        return rebuild(v, clean, manualRegions(v.getId()));
    }

    // ---------- 수동 박스 마스킹 (13) ----------

    /** 비율 좌표(0~1) 사각형을 수동 마스킹 영역으로 더하고 미리보기를 다시 만든다(13.1, 13.3). */
    public OwnerVersionView addManualMask(UUID ownerId, UUID resumeId, int no, ManualMaskRequest req) {
        ResumeVersion v = ownedVersion(ownerId, resumeId, no);
        if (v.isPublished()) {
            throw alreadyPublished();
        }
        if (req == null) {
            throw ApiException.validation("body", "요청 본문이 필요합니다.");
        }
        Double pageD = req.page();
        if (pageD == null || pageD.isNaN() || pageD != Math.rint(pageD) || pageD < 1 || pageD > v.getPageCount()) {
            throw ApiException.validation("page", "페이지 번호는 1~" + v.getPageCount() + " 범위의 정수여야 합니다.");
        }
        int page = pageD.intValue();
        for (var e : Map.of("x", opt(req.x()), "y", opt(req.y()), "w", opt(req.w()), "h", opt(req.h())).entrySet()) {
            double d = e.getValue();
            if (Double.isNaN(d) || Double.isInfinite(d) || d < 0 || d > 1) {
                throw ApiException.validation(e.getKey(), "0 이상 1 이하의 숫자여야 합니다.");
            }
        }
        if (req.x() + req.w() > 1 + 1e-9 || req.y() + req.h() > 1 + 1e-9) {
            throw ApiException.validation("box", "박스가 페이지 밖으로 나갑니다.");
        }
        PageDims dims = images.dimsByVersion(v.getId()).stream().filter(d -> d.pageNo() == page).findFirst()
                .orElseThrow(ApiException::notFound);
        // 픽셀 격자에 맞춘다: 왼쪽·위는 내림, 오른쪽·아래는 올림.
        int x0 = (int) Math.floor(req.x() * dims.widthPx());
        int y0 = (int) Math.floor(req.y() * dims.heightPx());
        int x1 = Math.min(dims.widthPx(), (int) Math.ceil((req.x() + req.w()) * dims.widthPx()));
        int y1 = Math.min(dims.heightPx(), (int) Math.ceil((req.y() + req.h()) * dims.heightPx()));
        if (x1 - x0 < MIN_MANUAL_SIDE_PX || y1 - y0 < MIN_MANUAL_SIDE_PX) {
            throw ApiException.validation("box", "박스는 가로·세로 " + MIN_MANUAL_SIDE_PX + "픽셀 이상이어야 합니다.");
        }
        List<MaskRegion> manual = new ArrayList<>(manualRegions(v.getId()));
        if (manual.stream().filter(m -> m.page() == page).count() >= MAX_MANUAL_PER_PAGE) {
            throw ApiException.validation("box", "수동 박스는 페이지당 " + MAX_MANUAL_PER_PAGE + "개까지 가능합니다.");
        }
        double s = PageRenderer.SCALE;
        manual.add(new MaskRegion(page, RegionType.MANUAL, new Box((float) (x0 / s), (float) (y0 / s),
                (float) ((x1 - x0) / s), (float) ((y1 - y0) / s))));
        return rebuild(v, termList(v.getId()), manual);
    }

    /** 수동 영역 하나를 지우고 남은 영역으로 미리보기를 다시 만든다(13.2). */
    public OwnerVersionView deleteManualMask(UUID ownerId, UUID resumeId, int no, long maskId) {
        ResumeVersion v = ownedVersion(ownerId, resumeId, no);
        if (v.isPublished()) {
            throw alreadyPublished();
        }
        List<MaskRegionRow> rows = manualRows(v.getId());
        if (rows.stream().noneMatch(r -> r.getId() == maskId)) {
            throw ApiException.notFound();
        }
        return rebuild(v, termList(v.getId()),
                rows.stream().filter(r -> r.getId() != maskId).map(MaskRegionRow::toRegion).toList());
    }

    private static double opt(Double d) {
        return d == null ? Double.NaN : d;
    }

    private List<MaskRegionRow> manualRows(UUID versionId) {
        return regions.findByVersionIdOrderByIdAsc(versionId).stream()
                .filter(r -> r.getType() == RegionType.MANUAL).toList();
    }

    private List<MaskRegion> manualRegions(UUID versionId) {
        return manualRows(versionId).stream().map(MaskRegionRow::toRegion).toList();
    }

    /**
     * 초안 원본을 주어진 단어·수동 영역으로 다시 처리해 미리보기를 바꾼다. 처리는 트랜잭션 밖에서 하고,
     * 저장 직전에 행 잠금 아래에서 그사이 초안·단어·수동 영역이 바뀌지 않았는지 확인한다.
     */
    private OwnerVersionView rebuild(ResumeVersion v, List<String> newTerms, List<MaskRegion> newManual) {
        DraftSource src = liveDraft(v.getId());
        UUID id = v.getId();
        String seenHash = v.getPreviewHash();
        List<String> seenTerms = termList(id);
        List<MaskRegion> seenManual = manualRegions(id);
        Processed p = processor.process(src.getPdf(), newTerms, newManual);
        return tx.execute(status -> {
            ResumeVersion cur = versions.findByIdForUpdate(id).orElseThrow(ApiException::notFound);
            if (cur.isPublished()) {
                throw alreadyPublished();
            }
            DraftSource now = drafts.findById(id).orElseThrow(ResumeService::expired);
            if (isExpired(now)) {
                drafts.deleteByVersion(id);
                throw expired();
            }
            if (!Objects.equals(seenHash, cur.getPreviewHash()) || !Arrays.equals(src.getPdf(), now.getPdf())
                    || !seenTerms.equals(termList(id)) || !seenManual.equals(manualRegions(id))) {
                throw outdated();
            }
            terms.deleteByVersion(id);
            regions.deleteByVersion(id);
            images.deleteByVersion(id);
            saveTerms(id, newTerms);
            cur = versions.findById(id).orElseThrow(ApiException::notFound);
            storePreview(cur, p, null, newManual);
            return view(cur);
        });
    }

    // ---------- 게시 ----------

    public PublishResponse publish(UUID ownerId, UUID resumeId, int no, String previewHash, Boolean confirmed) {
        ResumeVersion v = ownedVersion(ownerId, resumeId, no);
        if (!Boolean.TRUE.equals(confirmed)) {
            throw ApiException.validation("confirmed", "모든 페이지를 확인했다는 확인값이 필요합니다.");
        }
        if (v.isPublished()) {
            throw alreadyPublished();
        }
        DraftSource src = liveDraft(v.getId());
        if (previewHash == null || !previewHash.equals(v.getPreviewHash())) {
            throw outdated();
        }
        List<String> verifiedTerms = termList(v.getId());
        List<MaskRegion> verifiedManual = manualRegions(v.getId());
        // 스캔본은 자동 마스킹이 없으므로 수동 박스를 하나도 그리지 않은 채로는 게시할 수 없다(13.5 보완).
        if (v.isNoText() && verifiedManual.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MANUAL_MASK_REQUIRED",
                    "글자를 읽을 수 없는 PDF는 가릴 곳을 직접 박스로 가린 뒤에 게시할 수 있습니다.");
        }
        verifyMasking(v, src.getPdf());
        UUID id = v.getId();
        return tx.execute(status -> {
            // 검증 이후 다른 요청이 초안·단어를 바꿨는지 행 잠금 아래에서 다시 확인한다.
            ResumeVersion cur = versions.findByIdForUpdate(id).orElseThrow(ApiException::notFound);
            if (cur.isPublished()) {
                throw alreadyPublished();
            }
            DraftSource now = drafts.findById(id).orElseThrow(ResumeService::expired);
            if (isExpired(now)) {
                drafts.deleteByVersion(id);
                throw expired();
            }
            if (!previewHash.equals(cur.getPreviewHash()) || !Arrays.equals(src.getPdf(), now.getPdf())
                    || !verifiedTerms.equals(termList(id)) || !verifiedManual.equals(manualRegions(id))) {
                throw outdated();
            }
            cur.publish();
            versions.save(cur);
            drafts.deleteByVersion(id);
            return new PublishResponse(cur.getVersionNo(), cur.getStatus(), cur.getPublishedAt());
        });
    }

    /** 4.4: 원본과 저장된 단어로 영역을 다시 계산해 저장된 영역이 덮는지, 게시할 PNG의 영역 픽셀이 검은색인지 검사. */
    private void verifyMasking(ResumeVersion v, byte[] pdf) {
        List<MaskRegion> stored = regions.findByVersionIdOrderByIdAsc(v.getId()).stream()
                .map(MaskRegionRow::toRegion).toList();
        Processed fresh = processor.analyze(pdf, termList(v.getId()));
        Map<Integer, byte[]> pngs = new LinkedHashMap<>();
        for (PageImage pi : images.findByVersionIdOrderByPageNoAsc(v.getId())) {
            pngs.put(pi.getPageNo(), pi.getPng());
        }
        List<Map<String, Object>> failures = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (MaskRegion need : fresh.plan().regions()) {
            boolean covered = stored.stream().anyMatch(s -> s.page() == need.page() && covers(s.box(), need.box()));
            byte[] png = pngs.get(need.page());
            boolean black = png != null && PageRenderer.verifyBlack(png, List.of(need), need.page());
            if ((!covered || !black) && seen.add(need.page() + ":" + need.type())) {
                failures.add(failure(need.page(), need.type()));
            }
        }
        for (MaskRegion s : stored) {
            byte[] png = pngs.get(s.page());
            if ((png == null || !PageRenderer.verifyBlack(png, List.of(s), s.page()))
                    && seen.add(s.page() + ":" + s.type())) {
                failures.add(failure(s.page(), s.type()));
            }
        }
        if (pngs.size() != v.getPageCount()) {
            for (int p = 1; p <= v.getPageCount(); p++) {
                if (!pngs.containsKey(p) && seen.add(p + ":PAGE")) {
                    failures.add(Map.of("page", p, "type", "PAGE"));
                }
            }
        }
        if (!failures.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MASKING_INCOMPLETE",
                    "가림이 덜 된 영역이 있어 게시할 수 없습니다.", Map.of(), failures);
        }
    }

    private static Map<String, Object> failure(int page, RegionType type) {
        return Map.of("page", page, "type", type.name());
    }

    private static boolean covers(Box outer, Box inner) {
        return inner.x() >= outer.x() - EPS && inner.y() >= outer.y() - EPS
                && inner.x() + inner.width() <= outer.x() + outer.width() + EPS
                && inner.y() + inner.height() <= outer.y() + outer.height() + EPS;
    }

    // ---------- 내부 ----------

    private void checkFile(byte[] pdf) {
        if (pdf == null) {
            throw ApiException.validation("file", "PDF 파일을 선택하세요.");
        }
        if (pdf.length > MAX_FILE_BYTES) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "파일은 5MB 이하여야 합니다.");
        }
    }

    private static List<String> validateTerms(List<String> requested) {
        if (requested == null) {
            throw ApiException.validation("terms", "가릴 단어 목록이 필요합니다.");
        }
        if (requested.size() > 50) {
            throw ApiException.validation("terms", "가릴 단어는 50개까지 가능합니다.");
        }
        Set<String> out = new LinkedHashSet<>();
        for (int i = 0; i < requested.size(); i++) {
            String t = requested.get(i) == null ? "" : requested.get(i).strip();
            if (t.length() < 2 || t.length() > 30) {
                throw ApiException.validation("terms[" + i + "]", "가릴 단어는 2~30자여야 합니다.");
            }
            if (t.chars().anyMatch(Character::isISOControl)) {
                throw ApiException.validation("terms[" + i + "]", "가릴 단어에 제어 문자를 쓸 수 없습니다.");
            }
            out.add(t);
        }
        return List.copyOf(out);
    }

    private void storePreview(ResumeVersion v, Processed p, byte[] pdfOrNull) {
        storePreview(v, p, pdfOrNull, List.of());
    }

    private void storePreview(ResumeVersion v, Processed p, byte[] pdfOrNull, List<MaskRegion> manual) {
        v.setNoText(p.textless());
        String text = p.ingest().lines().stream().map(LineText::text).collect(Collectors.joining("\n"));
        String warnings = p.ingest().warningPages().stream().map(String::valueOf)
                .collect(Collectors.joining(","));
        v.applyPreview(text, p.ingest().pages().size(), p.render().previewHash(), warnings,
                p.plan().unmatchedTerms(), p.plan().nameCandidate());
        versions.save(v);
        UUID id = v.getId();
        List<MaskRegionRow> rows = new ArrayList<>();
        p.plan().regions().forEach(r -> rows.add(new MaskRegionRow(id, r)));
        manual.forEach(r -> rows.add(new MaskRegionRow(id, r)));
        regions.saveAll(rows);
        List<byte[]> pngs = p.render().pngs();
        List<PageImage> pageImages = new ArrayList<>();
        for (int i = 0; i < pngs.size(); i++) {
            BufferedImage bi = decode(pngs.get(i));
            pageImages.add(new PageImage(id, i + 1, pngs.get(i), bi.getWidth(), bi.getHeight()));
        }
        images.saveAll(pageImages);
        if (pdfOrNull != null) {
            drafts.save(new DraftSource(id, pdfOrNull, Instant.now().plus(DRAFT_TTL)));
        }
    }

    private static BufferedImage decode(byte[] png) {
        try {
            return ImageIO.read(new ByteArrayInputStream(png));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void saveTerms(UUID versionId, List<String> list) {
        terms.saveAll(list.stream().map(t -> new MaskTerm(versionId, t)).toList());
    }

    private List<String> termList(UUID versionId) {
        return terms.findByVersionIdOrderByIdAsc(versionId).stream().map(MaskTerm::getTerm).toList();
    }

    private ResumeVersion lastVersion(UUID resumeId) {
        List<ResumeVersion> all = versions.findByResumeIdOrderByVersionNoAsc(resumeId);
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    private Resume owned(UUID ownerId, UUID resumeId) {
        return resumes.findByIdAndOwnerId(resumeId, ownerId).orElseThrow(ApiException::notFound);
    }

    private ResumeVersion ownedVersion(UUID ownerId, UUID resumeId, int no) {
        Resume r = owned(ownerId, resumeId);
        return versions.findByResumeIdAndVersionNo(r.getId(), no).orElseThrow(ApiException::notFound);
    }

    private OwnerVersionView view(ResumeVersion v) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (RegionType t : List.of(RegionType.EMAIL, RegionType.PHONE, RegionType.URL, RegionType.TERM,
                RegionType.IMAGE, RegionType.MANUAL, RegionType.IDNUM, RegionType.ADDRESS, RegionType.HANDLE)) {
            counts.put(t.name(), 0);
        }
        List<MaskRegionRow> manualRows = new ArrayList<>();
        for (MaskRegionRow r : regions.findByVersionIdOrderByIdAsc(v.getId())) {
            counts.computeIfPresent(r.getType().name(), (k, n) -> n + 1);
            if (r.getType() == RegionType.MANUAL) {
                manualRows.add(r);
            }
        }
        List<ManualMask> manualMasks = new ArrayList<>();
        if (!manualRows.isEmpty()) {
            Map<Integer, PageDims> dims = images.dimsByVersion(v.getId()).stream()
                    .collect(Collectors.toMap(PageDims::pageNo, d -> d));
            for (MaskRegionRow r : manualRows) {
                PageDims d = dims.get(r.getPageNo());
                if (d == null) {
                    continue;
                }
                Box b = r.toRegion().box();
                double s = PageRenderer.SCALE;
                manualMasks.add(new ManualMask(r.getId(), r.getPageNo(), b.x() * s / d.widthPx(),
                        b.y() * s / d.heightPx(), b.width() * s / d.widthPx(), b.height() * s / d.heightPx()));
            }
        }
        List<String> warnings = new ArrayList<>();
        if (v.isNoText()) {
            warnings.add(NO_TEXT_WARNING);
        }
        if (v.getWarnings() != null && !v.getWarnings().isEmpty()) {
            for (String page : v.getWarnings().split(",")) {
                warnings.add(page + "쪽: " + WARNING_TEXT);
            }
        }
        Preview preview = new Preview(v.getPageCount(), counts, v.getUnmatchedTermList(), v.getNameCandidate(),
                warnings, v.getPreviewHash(), manualMasks, v.isNoText());
        return new OwnerVersionView(v.getStatus(), v.getExtractedText(), termList(v.getId()), preview,
                v.getVersionNo(), v.getPublishedAt());
    }

    private static ApiException accountGone() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "익명 토큰이 없거나 올바르지 않습니다.");
    }

    private static ApiException alreadyPublished() {
        return new ApiException(HttpStatus.CONFLICT, "ALREADY_PUBLISHED", "이미 게시된 버전입니다.");
    }

    /** 만료 시각이 지난 원본은 정리 작업을 기다리지 않고 즉시 지우고 410으로 거부한다(4.7). */
    private DraftSource liveDraft(UUID versionId) {
        DraftSource src = drafts.findById(versionId).orElseThrow(ResumeService::expired);
        if (isExpired(src)) {
            tx.executeWithoutResult(s -> drafts.deleteByVersion(versionId));
            throw expired();
        }
        return src;
    }

    private static boolean isExpired(DraftSource src) {
        return !src.getExpiresAt().isAfter(Instant.now());
    }

    private static ApiException outdated() {
        return new ApiException(HttpStatus.CONFLICT, "PREVIEW_OUTDATED",
                "미리보기가 최신이 아닙니다. 미리보기를 다시 확인한 뒤 게시하세요.");
    }

    private static ApiException expired() {
        return new ApiException(HttpStatus.GONE, "DRAFT_SOURCE_EXPIRED",
                "초안 원본이 만료되었습니다. 같은 PDF를 다시 올려 주세요.");
    }
}
