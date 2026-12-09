package dev.kirothon.resume.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "anon_user")
public class AnonUser {
    @Id
    private UUID id;

    @Column(nullable = false, length = 20)
    private String nickname;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64, columnDefinition = "char(64)")
    private String tokenHash;

    /** 복구 코드의 SHA-256 해시(요구사항 14.1). 샘플 사용자는 null. */
    @Column(name = "recovery_hash", unique = true, length = 64, columnDefinition = "char(64)")
    private String recoveryHash;

    @Column(nullable = false)
    private boolean sample;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AnonUser() {
    }

    public AnonUser(String nickname, String tokenHash) {
        this.id = UUID.randomUUID();
        this.nickname = nickname;
        this.tokenHash = tokenHash;
        this.createdAt = Instant.now();
    }

    public AnonUser(String nickname, String tokenHash, String recoveryHash) {
        this(nickname, tokenHash);
        this.recoveryHash = recoveryHash;
    }

    /** 복구 성공 시 토큰 해시를 바꾼다. 이전 토큰은 더 이상 어떤 행과도 일치하지 않는다(14.2). */
    public void replaceToken(String newTokenHash) {
        this.tokenHash = newTokenHash;
    }

    public UUID getId() {
        return id;
    }

    public String getNickname() {
        return nickname;
    }

    public boolean isSample() {
        return sample;
    }
}
