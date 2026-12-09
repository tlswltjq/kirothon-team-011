package dev.kirothon.resume.resume;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "resume", indexes = @Index(name = "idx_resume_owner", columnList = "owner_id"))
public class Resume {
    @Id
    private UUID id;

    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;

    @Column(nullable = false, length = 60)
    private String title;

    @Column(name = "target_role", nullable = false, length = 40)
    private String targetRole;

    @Column(nullable = false)
    private boolean sample;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Resume() {
    }

    public Resume(UUID ownerId, String title, String targetRole) {
        this.id = UUID.randomUUID();
        this.ownerId = ownerId;
        this.title = title;
        this.targetRole = targetRole;
        this.createdAt = Instant.now();
    }

    /** 주인이 평가자에게 남기는 한 줄 요청(요구사항 37). 평가자에게 글자 그대로 보인다. 없으면 null. */
    @Column(name = "review_focus", length = 100)
    private String reviewFocus;

    public String getReviewFocus() {
        return reviewFocus;
    }

    public void setReviewFocus(String reviewFocus) {
        this.reviewFocus = reviewFocus == null || reviewFocus.isEmpty() ? null : reviewFocus;
    }

    /** 제목과 지원 직무를 고친다(요구사항 33). 값 검증은 서비스가 한다. */
    public void rename(String title, String targetRole) {
        this.title = title;
        this.targetRole = targetRole;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public String getTitle() {
        return title;
    }

    public String getTargetRole() {
        return targetRole;
    }

    public boolean isSample() {
        return sample;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
