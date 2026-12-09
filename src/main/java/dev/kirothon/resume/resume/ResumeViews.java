package dev.kirothon.resume.resume;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 응답 DTO(design.md JSON 계약). 엔티티를 직접 직렬화하지 않는다. */
public final class ResumeViews {
    private ResumeViews() {
    }

    /** 수동 마스킹 영역(13.1). 좌표는 페이지 크기에 대한 비율(0~1), 왼쪽 위 원점. id는 미리보기를 다시 만들면 바뀐다. */
    public record ManualMask(long id, int page, double x, double y, double w, double h) {
    }

    public record ManualMaskRequest(Double page, Double x, Double y, Double w, Double h) {
    }

    public record Preview(int pageCount, Map<String, Integer> counts, List<String> unmatchedTerms,
                          String nameCandidate, List<String> warnings, String previewHash,
                          List<ManualMask> manualMasks, boolean noText) {
    }

    /** OwnerVersionView + {versionNo, publishedAt}. */
    public record OwnerVersionView(String status, String extractedText, List<String> maskTerms, Preview preview,
                                   int versionNo, Instant publishedAt) {
    }

    public record UploadResponse(UUID resumeId, int versionNo, OwnerVersionView version) {
    }

    public record PublishResponse(int versionNo, String status, Instant publishedAt) {
    }

    public record ResumeSummary(UUID resumeId, String title, String targetRole, int latestVersionNo,
                                int reviewCount, int newReviewCount) {
    }

    /** versionId는 주인이 평가 부탁 링크를 만들 때 쓴다(요구사항 34). */
    public record VersionSummary(UUID versionId, int versionNo, String status, Instant publishedAt, int pageCount,
                                 int reviewCount, Double averageScore, int newReviewCount, boolean paused,
                                 boolean privacyFlagged, Integer privacyFlagPage,
                                 int pinCount, int resolvedPinCount) {
    }

    public record MetaRequest(String title, String targetRole, String reviewFocus) {
    }

    public record PauseRequest(Boolean paused) {
    }

    public record ResumeDetail(UUID resumeId, String title, String targetRole, String reviewFocus,
                               List<VersionSummary> versions) {
    }

    /** 변경 비교(요구사항 10). type은 KEPT·REMOVED·ADDED. 주인 전용. */
    public record DiffLine(String type, String text) {
    }

    public record VersionDiff(int fromVersionNo, int toVersionNo, int added, int removed, int kept,
                              boolean noText, List<DiffLine> lines) {
    }

    public record TermsRequest(List<String> terms) {
    }

    public record PublishRequest(String previewHash, Boolean confirmed) {
    }
}
