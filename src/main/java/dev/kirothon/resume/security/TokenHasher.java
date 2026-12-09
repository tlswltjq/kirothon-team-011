package dev.kirothon.resume.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** 토큰 발급(256비트)과 SHA-256 해시. 복구 코드(작업 12)도 같은 해시를 쓸 수 있다. */
public final class TokenHasher {
    private static final SecureRandom RANDOM = new SecureRandom();

    private TokenHasher() {
    }

    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static final char[] CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    /** 복구 코드: 헷갈리는 글자(0·O·1·I)를 뺀 32글자에서 20자(100비트), 5자씩 '-'로 끊는다. */
    public static String newRecoveryCode() {
        StringBuilder sb = new StringBuilder(23);
        for (int i = 0; i < 20; i++) {
            if (i > 0 && i % 5 == 0) {
                sb.append('-');
            }
            sb.append(CODE_ALPHABET[RANDOM.nextInt(CODE_ALPHABET.length)]);
        }
        return sb.toString();
    }

    /** 입력한 복구 코드에서 공백·'-'를 빼고 대문자로 바꾼다. 형식이 아니면 null. */
    public static String normalizeRecoveryCode(String input) {
        if (input == null || input.length() > 64) {
            return null;
        }
        String s = input.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
        return s.matches("[A-HJ-NP-Z2-9]{20}") ? s : null;
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
