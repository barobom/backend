package com.barobom.backend.auth;

import com.barobom.backend.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

/** 환자 가입과 공통 로그인을 처리하고 현재 권한·승인 상태를 응답한다. */
@Service
public class AuthService {
    private final UserAccountRepository users;
    private final PasswordEncoder passwords;
    private final JwtEncoder encoder;
    private final String issuer;
    private final String audience;
    private final String dummyHash;
    private final AccountProfileService profiles;
    private final SignupPolicyService signupPolicy;
    /** 계정 저장·비밀번호·토큰 발급·현재 프로필 조회 기능을 연결한다. */
    public AuthService(UserAccountRepository users, PasswordEncoder passwords, JwtEncoder encoder,
            @Value("${app.jwt.issuer}") String issuer, @Value("${app.jwt.audience}") String audience,
            AccountProfileService profiles, SignupPolicyService signupPolicy) {
        this.users = users; this.passwords = passwords; this.encoder = encoder;
        this.issuer = issuer; this.audience = audience;
        this.profiles = profiles;
        this.signupPolicy = signupPolicy;
        // 없는 이메일도 비밀번호 비교를 수행하도록 비교용 해시를 준비한다.
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }
    /** 환자 계정을 저장하고 중복 이메일은 가입 충돌로 안내한다. */
    public AuthDtos.Account signup(AuthDtos.Signup input) {
        // 1. 비밀번호 규칙과 사용자가 동의한 안내 버전을 확인한다.
        validatePassword(input.password());
        signupPolicy.validate(input.agreements());
        try {
            // 2. 전화번호의 하이픈을 제거하고 서버 시각으로 동의를 기록해 저장한다.
            AuthDtos.SignupPolicy policy = signupPolicy.current();
            UserAccount account = users.saveAndFlush(UserAccount.patient(normalize(input.email()),
                    passwords.encode(input.password()), input.name(), input.phoneNumber().replace("-", ""),
                    policy.termsVersion(), policy.privacyVersion(), Instant.now()));
            // 3. 비밀번호와 동의 기록을 제외한 계정 정보만 반환한다.
            return profiles.profile(account);
        } catch (DataIntegrityViolationException e) {
            // 4. 저장 실패 중 MySQL 중복 오류만 이메일 충돌로 변환한다.
            Throwable cause = e;
            while (cause != null) {
                if (cause instanceof java.sql.SQLException sql && "23000".equals(sql.getSQLState()) && sql.getErrorCode() == 1062) {
                    throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "이미 사용 중인 이메일입니다.");
                }
                cause = cause.getCause();
            }
            throw e;
        }
    }
    /** 모든 회원이 같은 로그인 API에서 토큰과 페이지 분기 정보를 받도록 한다. */
    public AuthDtos.Token login(AuthDtos.Login input) {
        // 1. 계정을 찾고 비밀번호를 검증한다. 미등록 계정도 해시 비교를 수행한다.
        validatePassword(input.password());
        Optional<UserAccount> found = users.findByEmail(normalize(input.email()));
        boolean matches = passwords.matches(input.password(), found.map(UserAccount::getPasswordHash).orElse(dummyHash));
        if (found.isEmpty() || !matches) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호를 확인해 주세요.");
        }
        // 2. 로그인 시점의 DB 권한과 병원 신청 상태를 확인한다.
        UserAccount account = found.orElseThrow();
        AuthDtos.Account profile = profiles.profile(account);
        // 3. 15분 유효한 토큰을 만들며 승인된 병원 ID만 담는다.
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience))
                .subject(account.getId().toString()).issuedAt(now).expiresAt(now.plusSeconds(900))
                .claim("role", account.getRole().name());
        if (profile.hospitalId() != null) claims.claim("hospital_id", profile.hospitalId().toString());
        String token = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).getTokenValue();
        // 4. 프론트가 회원별 페이지로 이동할 수 있도록 상태를 함께 반환한다.
        return new AuthDtos.Token(token, "Bearer", 900, profile.role(), profile.approvalStatus(), profile.hospitalId());
    }
    /** 로그인 이메일의 앞뒤 공백을 제거하고 소문자로 통일한다. */
    private static String normalize(String email) { return email.strip().toLowerCase(Locale.ROOT); }
    /** BCrypt가 처리할 수 있는 비밀번호 바이트 길이인지 확인한다. */
    private static void validatePassword(String password) {
        int size = password.getBytes(StandardCharsets.UTF_8).length;
        if (size < 8 || size > 72) throw new ApiException(HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST", "비밀번호는 UTF-8 기준 8~72바이트여야 합니다.");
    }
}
