package com.barobom.backend.auth;

import com.barobom.backend.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.HttpStatus;

/** 환자·병원 가입과 공통 로그인에 같은 이메일·비밀번호 규칙을 적용한다. */
public final class AccountInputRules {
    /** 입력 규칙을 제공하는 클래스이므로 직접 생성하지 않는다. */
    private AccountInputRules() { }

    /** 이메일의 앞뒤 공백을 제거하고 소문자로 통일한다. */
    public static String normalizeEmail(String email) { return email.strip().toLowerCase(Locale.ROOT); }

    /** BCrypt가 처리할 수 있는 비밀번호 바이트 길이인지 확인한다. */
    public static void validatePassword(String password) {
        int size = password.getBytes(StandardCharsets.UTF_8).length;
        if (size < 8 || size > 72) throw new ApiException(HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST", "비밀번호는 UTF-8 기준 8~72바이트여야 합니다.");
    }
}
