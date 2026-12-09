package dev.kirothon.resume.user;

import dev.kirothon.resume.security.AnonTokenFilter;
import dev.kirothon.resume.security.TokenHasher;
import dev.kirothon.resume.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
public class UserController {
    static final String RECOVERY_COOKIE = "recovery_session";

    private final AnonUserRepository users;
    private final RecoveryService recovery;

    public UserController(AnonUserRepository users, RecoveryService recovery) {
        this.users = users;
        this.recovery = recovery;
    }

    public record CreateUserRequest(
            @NotNull(message = "닉네임을 입력하세요.")
            @Size(min = 2, max = 20, message = "닉네임은 앞뒤 공백을 뺀 2~20자여야 합니다.")
            String nickname) {
        public CreateUserRequest {
            nickname = nickname == null ? null : nickname.strip();
        }
    }

    /** recoveryCode는 이 응답에서만 한 번 내보낸다(14.1). 서버에는 해시만 남는다. */
    public record CreateUserResponse(String token, String nickname, String recoveryCode) {
    }

    public record RecoverRequest(String code) {
    }

    public record RecoverResponse(String token, String nickname) {
    }

    public record RecoveryCodeResponse(String recoveryCode) {
    }

    public record MeResponse(String nickname) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreateUserResponse create(@Valid @RequestBody CreateUserRequest request) {
        String token = TokenHasher.newToken();
        String code = TokenHasher.newRecoveryCode();
        users.save(new AnonUser(request.nickname(), TokenHasher.sha256Hex(token), recoveryHash(code)));
        return new CreateUserResponse(token, request.nickname(), code);
    }

    /** 인증 없이 호출한다. 실패 횟수는 복구 전용 세션 쿠키 기준으로 센다(14.3). */
    @PostMapping("/recover")
    public ResponseEntity<RecoverResponse> recover(
            @CookieValue(value = RECOVERY_COOKIE, required = false) String session,
            @RequestBody RecoverRequest request, HttpServletRequest http, HttpServletResponse response) {
        String sid = session;
        if (sid == null || !sid.matches("[A-Za-z0-9_-]{43}")) {
            sid = TokenHasher.newToken();
            // 실패 응답(401·429)에도 쿠키가 실리도록 서비스 호출 전에 헤더를 붙인다.
            response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(RECOVERY_COOKIE, sid).httpOnly(true)
                    .sameSite("Strict").secure(http.isSecure()).path("/api/users/recover").build().toString());
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        RecoveryService.Recovered r = recovery.recover(sid, request.code());
        return ResponseEntity.ok(new RecoverResponse(r.token(), r.nickname()));
    }

    /** 복구 코드를 새로 만든다. 이전 코드는 못 쓰게 된다. 코드가 없던(이전 버전에서 만든) 사용자도 여기서 받는다. */
    @PostMapping("/me/recovery-code")
    public ResponseEntity<RecoveryCodeResponse> reissue(
            @RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user) {
        String code = TokenHasher.newRecoveryCode();
        if (users.replaceRecoveryHash(user.getId(), recoveryHash(code)) != 1) {
            throw ApiException.notFound();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new RecoveryCodeResponse(code));
    }

    private static String recoveryHash(String code) {
        return TokenHasher.sha256Hex(TokenHasher.normalizeRecoveryCode(code));
    }

    @GetMapping("/me")
    public MeResponse me(@RequestAttribute(AnonTokenFilter.USER_ATTRIBUTE) AnonUser user) {
        return new MeResponse(user.getNickname());
    }
}
