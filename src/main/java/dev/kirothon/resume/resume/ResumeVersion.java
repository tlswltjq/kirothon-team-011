package dev.kirothon.resume.resume;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "resume_version",
        uniqueConstraints = @UniqueConstraint(columnNames = {"resume_id", "version_no"}),
        indexes = @Index(name = "idx_version_resume", columnList = "resume_id"))
public class ResumeVersion {
    public static final String DRAFT = "DRAFT";
    public static final String PUBLISHED = "PUBLISHED";

    /** unmatched_terms 컬럼 구분자(가릴 단어에는 제어 문자를 허용하지 않는다). */
    static final String SEP = "\u001F";

    @Id
    private UUID id;

    @Column(name = "resume_id", nullable = false)
    private UUID resumeId;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(nullable = false, length = 10)
    private String status;

    @Lob
    @Column(name = "extracted_text", nullable = false)
    private String extractedText;

    @Column(name = "page_count", nullable = false)
    private int pageCount;

    @Column(name = "preview_hash", nullable = false, length = 64)
    private String previewHash;

    /** 글자를 읽지 못한 페이지 번호(쉼표 구분). */
    @Column(length = 1000)
    private String warnings;

    /** 데이터 모델에 없는 보조 컬럼: 미리보기의 "일치 없음" 단어(주인 전용). */
    @Column(name = "unmatched_terms", length = 2000)
    private String unmatchedTerms;

    /** 데이터 모델에 없는 보조 컬럼: 이름 후보(주인 전용, 게시 시 지움). */
    @Column(name = "name_candidate", length = 100)
    private String nameCandidate;

    /** 텍스트 레이어가 없어 자동 마스킹을 못 한 버전(13.5). 이전 행은 null(=false). */
    @Column(name = "no_text")
    private Boolean noText;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    /** 주인이 이 버전의 평가 목록을 마지막으로 연 시각(요구사항 23). 그 뒤에 온 평가가 '새 평가'다. */
    @Column(name = "reviews_seen_at")
    private Instant reviewsSeenAt;

    /** 주인이 평가 받기를 멈춘 시각(요구사항 24). 멈춘 버전은 평가 대상에서 빠지고 받은 평가는 남는다. */
    @Column(name = "paused_at")
    private Instant pausedAt;

    /** 평가자가 개인정보가 보인다고 처음 알린 시각(요구사항 35). 버전마다 한 번만 기록한다. */
    @Column(name = "privacy_flagged_at")
    private Instant privacyFlaggedAt;

    /** 알린 사람이 고른 쪽 번호(없을 수 있다). */
    @Column(name = "privacy_flag_page")
    private Integer privacyFlagPage;

    /** 주인이 알림을 확인하고 다시 평가를 받기로 한 시각. */
    @Column(name = "privacy_ack_at")
    private Instant privacyAckAt;

    protected ResumeVersion() {
    }

    public ResumeVersion(UUID resumeId, int versionNo) {
        this.id = UUID.randomUUID();
        this.resumeId = resumeId;
        this.versionNo = versionNo;
        this.status = DRAFT;
        this.createdAt = Instant.now();
    }

    public void applyPreview(String extractedText, int pageCount, String previewHash, String warnings,
                             List<String> unmatched, String nameCandidate) {
        this.extractedText = extractedText;
        this.pageCount = pageCount;
        this.previewHash = previewHash;
        this.warnings = warnings;
        this.unmatchedTerms = String.join(SEP, unmatched);
        this.nameCandidate = nameCandidate;
    }

    public void publish() {
        this.status = PUBLISHED;
        this.publishedAt = Instant.now();
        this.nameCandidate = null;
    }

    public void setNoText(boolean noText) {
        this.noText = noText;
    }

    public boolean isNoText() {
        return Boolean.TRUE.equals(noText);
    }

    public boolean isPaused() {
        return pausedAt != null;
    }

    /** 주인이 아직 확인하지 않은 개인정보 알림이 있는가. */
    public boolean isPrivacyFlagOpen() {
        return privacyFlaggedAt != null && privacyAckAt == null;
    }

    public Integer getPrivacyFlagPage() {
        return privacyFlagPage;
    }

    public boolean isPublished() {
        return PUBLISHED.equals(status);
    }

    public UUID getId() {
        return id;
    }

    public UUID getResumeId() {
        return resumeId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public String getStatus() {
        return status;
    }

    public String getExtractedText() {
        return extractedText;
    }

    public int getPageCount() {
        return pageCount;
    }

    public String getPreviewHash() {
        return previewHash;
    }

    public String getWarnings() {
        return warnings;
    }

    public List<String> getUnmatchedTermList() {
        return unmatchedTerms == null || unmatchedTerms.isEmpty() ? List.of() : List.of(unmatchedTerms.split(SEP));
    }

    public String getNameCandidate() {
        return nameCandidate;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }
}
