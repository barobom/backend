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

/** Registers patients and issues short-lived access tokens; privileged accounts require a separate approval path. */
@Service
public class AuthService {
    private final UserAccountRepository users;
    private final PasswordEncoder passwords;
    private final JwtEncoder encoder;
    private final String issuer;
    private final String audience;
    private final String dummyHash;
    public AuthService(UserAccountRepository users, PasswordEncoder passwords, JwtEncoder encoder,
            @Value("${app.jwt.issuer}") String issuer, @Value("${app.jwt.audience}") String audience) {
        this.users = users; this.passwords = passwords; this.encoder = encoder;
        this.issuer = issuer; this.audience = audience;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }
    public AuthDtos.Account signup(AuthDtos.Signup input) {
        validatePassword(input.password());
        try {
            UserAccount account = users.saveAndFlush(UserAccount.patient(normalize(input.email()),
                    passwords.encode(input.password()), input.name().strip()));
            return AuthDtos.Account.from(account);
        } catch (DataIntegrityViolationException e) {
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
    public AuthDtos.Token login(AuthDtos.Login input) {
        validatePassword(input.password());
        Optional<UserAccount> found = users.findByEmail(normalize(input.email()));
        boolean matches = passwords.matches(input.password(), found.map(UserAccount::getPasswordHash).orElse(dummyHash));
        if (found.isEmpty() || !matches) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호를 확인해 주세요.");
        }
        UserAccount account = found.orElseThrow();
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience))
                .subject(account.getId().toString()).issuedAt(now).expiresAt(now.plusSeconds(900))
                .claim("role", account.getRole().name());
        if (account.getHospitalId() != null) claims.claim("hospital_id", account.getHospitalId().toString());
        String token = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).getTokenValue();
        return new AuthDtos.Token(token, "Bearer", 900);
    }
    public AuthDtos.Account current(String subject) {
        UUID id;
        try { id = UUID.fromString(subject); }
        catch (IllegalArgumentException e) { throw invalidToken(); }
        return users.findById(id).map(AuthDtos.Account::from).orElseThrow(AuthService::invalidToken);
    }
    private static ApiException invalidToken() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "인증 정보를 확인해 주세요.");
    }
    private static String normalize(String email) { return email.strip().toLowerCase(Locale.ROOT); }
    private static void validatePassword(String password) {
        int size = password.getBytes(StandardCharsets.UTF_8).length;
        if (size < 8 || size > 72) throw new ApiException(HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST", "비밀번호는 UTF-8 기준 8~72바이트여야 합니다.");
    }
}
