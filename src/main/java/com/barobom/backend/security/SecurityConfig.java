package com.barobom.backend.security;

import com.barobom.backend.common.*;
import com.barobom.backend.auth.Role;
import com.barobom.backend.auth.AccountStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import com.barobom.backend.hospital.HospitalStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.*;

/** JWT로 로그인 여부를 확인하고 DB의 현재 권한에 따라 회원별 API 접근을 제한한다. */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    /** 비밀번호를 BCrypt 비용 12로 해시하고 비교한다. */
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    /** 환경 변수의 키 형식과 길이를 확인해 JWT 서명 키를 만든다. */
    @Bean SecretKey jwtKey(@Value("${app.jwt.secret}") String encoded) {
        // 1. 환경 변수에 저장된 Base64 값을 원래 키 바이트로 변환한다.
        byte[] bytes;
        try { bytes = Base64.getDecoder().decode(encoded); }
        catch (IllegalArgumentException e) { throw new IllegalStateException("JWT key must be base64 encoded"); }
        // 2. 최소 32바이트인지 확인한 뒤 HMAC 서명 키로 사용한다.
        if (bytes.length < 32) throw new IllegalStateException("JWT key must contain at least 32 random bytes");
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
    /** 서버 서명 키로 JWT를 발급할 도구를 만든다. */
    @Bean JwtEncoder jwtEncoder(SecretKey key) { return new NimbusJwtEncoder(new ImmutableSecret<>(key)); }
    /** JWT 서명·발급자·대상·만료와 필수 값의 형식을 검사한다. */
    @Bean JwtDecoder jwtDecoder(SecretKey key, @Value("${app.jwt.issuer}") String issuer,
            @Value("${app.jwt.audience}") String audience) {
        // 1. 서명 알고리즘과 키를 고정한다.
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        // 2. 토큰 값의 형식을 검사한다. 실제 접근 권한은 DB에서 별도로 결정한다.
        OAuth2TokenValidator<Jwt> claims = token -> {
            boolean valid = token.getAudience().contains(audience) && token.getExpiresAt() != null
                    && token.getSubject() != null && token.getClaimAsString("role") != null;
            try { UUID.fromString(token.getSubject()); com.barobom.backend.auth.Role.valueOf(token.getClaimAsString("role")); }
            catch (RuntimeException e) { valid = false; }
            return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Invalid required claims", null));
        };
        // 3. 발급자·만료 검사와 위 필수 값 검사를 함께 적용한다.
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer), claims));
        return decoder;
    }
    /** 공개 API와 회원별 경로를 구분하고 인증·접근 실패를 공통 형식으로 응답한다. */
    @Bean SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper json, CorsConfigurationSource corsConfigurationSource,
            AccountJwtAuthenticationConverter converter) throws Exception {
        // 1. 쿠키 세션 없이 Bearer 토큰으로 인증하고 허용한 프론트 출처만 연결한다.
        http.csrf(csrf -> csrf.disable()).cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 2. 병원 권한은 DB의 승인·소속·이용 상태 검사를 통과한 계정에만 부여된다.
                .authorizeHttpRequests(a -> a
                    // 가입 전 진료과 선택을 위해 이 경로의 GET만 공개한다.
                    .requestMatchers(HttpMethod.GET, "/api/v1/departments").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/hospital-applications/policy").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/hospital-applications").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/auth/signup-policy", "/api/v1/system/info", "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/docs/swagger-ui-ko.js", "/contracts/mvp-openapi-draft.json").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/auth/signup", "/api/v1/auth/login").permitAll()
                    // 정지 회원도 본인 상태를 확인할 수 있다. 나머지 비공개 경로는 이용 상태를 검사한다.
                    .requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated()
                    .requestMatchers("/api/v1/admin/**").hasRole("SYSTEM_ADMIN")
                    .requestMatchers("/api/v1/hospital/**").hasRole("HOSPITAL_ADMIN")
                    .requestMatchers("/api/v1/patient/**").hasRole("PATIENT")
                    // 병원 탐색·상세·예약 가능 시간은 환자 화면에서만 사용한다.
                    .requestMatchers("/api/v1/hospitals/**").hasRole("PATIENT")
                    .anyRequest().access((authentication, context) -> new AuthorizationDecision(
                            authentication.get() instanceof AccountAuthenticationToken token
                                    && token.getAccount().accountStatus() == AccountStatus.ACTIVE)))
                // 3. 로그인 실패와 권한 부족을 구분해 응답한다.
                .exceptionHandling(e -> e.authenticationEntryPoint((req,res,ex) -> writeError(json,req,res,401,"UNAUTHORIZED","로그인이 필요합니다."))
                    .accessDeniedHandler((req,res,ex) -> writeAccessDenied(json,req,res)))
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter))
                    .authenticationEntryPoint((req,res,ex) -> writeAuthenticationFailure(json,req,res,ex))
                    .accessDeniedHandler((req,res,ex) -> writeAccessDenied(json,req,res)));
        return http.build();
    }
    /** 설정에 등록된 프론트 주소의 API 호출만 허용한다. */
    @Bean CorsConfigurationSource corsConfigurationSource(@Value("${app.cors.allowed-origins}") String allowed) {
        // 1. 설정에 등록한 프론트 주소 목록을 읽는다.
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(Arrays.stream(allowed.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList());
        // 2. 허용할 메서드·헤더를 정하고 전체 API에 적용한다.
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        // 예약 생성에 필요한 헤더가 빠지면 브라우저가 실제 요청을 보내기 전에 차단한다.
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Request-ID", "Idempotency-Key"));
        config.setExposedHeaders(List.of("X-Request-ID"));
        config.setAllowCredentials(false);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
    /** 계정 DB 장애는 재시도 가능한 503으로, 잘못된 토큰은 기존 401로 안내한다. */
    private static void writeAuthenticationFailure(ObjectMapper json, HttpServletRequest req, HttpServletResponse res,
            AuthenticationException failure) throws IOException {
        if (failure instanceof AccountLookupUnavailableException) {
            writeError(json, req, res, 503, "AUTHENTICATION_UNAVAILABLE", "일시적으로 계정 상태를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");
            return;
        }
        writeError(json, req, res, 401, "UNAUTHORIZED", "인증 정보를 확인해 주세요.");
    }
    /** 승인·소속 미확인과 이용 정지를 구분하고 다른 권한 부족은 일반 오류로 응답한다. */
    private static void writeAccessDenied(ObjectMapper json, HttpServletRequest req, HttpServletResponse res) throws IOException {
        // 1. 정지 회원의 업무 요청은 역할 부족과 구분해 정지 안내를 보낸다.
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof AccountAuthenticationToken token && token.getAccount().accountStatus() == AccountStatus.SUSPENDED) {
            writeError(json, req, res, 403, "ACCOUNT_SUSPENDED", "이용 정지된 회원입니다. 관리자에게 문의해 주세요.");
            return;
        }
        // 2. 병원 관리 경로에서는 병원 이용 정지와 승인·소속 미확인을 구분한다.
        if (req.getRequestURI().startsWith("/api/v1/hospital/")
                && authentication instanceof AccountAuthenticationToken token
                && token.getAccount().role() == Role.HOSPITAL_ADMIN && !token.getAccount().canAccessHospital()) {
            // 정지 병원은 승인 대기와 다른 안내를 보내고 재로그인으로 우회할 수 없게 한다.
            boolean suspended = token.getAccount().hospitalStatus() == HospitalStatus.SUSPENDED;
            writeError(json, req, res, 403, suspended ? "HOSPITAL_SUSPENDED" : "HOSPITAL_APPROVAL_REQUIRED",
                    suspended ? "이용 정지된 병원입니다. 관리자에게 문의해 주세요." : "병원 승인과 소속 정보를 확인해 주세요.");
            return;
        }
        // 3. 다른 역할의 경로나 다른 병원 소속에 대한 접근은 일반 권한 부족으로 안내한다.
        writeError(json, req, res, 403, "ACCESS_DENIED", "접근 권한이 없습니다.");
    }
    /** 민감한 정보 없이 공통 오류 응답과 추적용 요청 ID를 전달한다. */
    private static void writeError(ObjectMapper json, HttpServletRequest req, HttpServletResponse res,
            int status, String code, String message) throws IOException {
        res.setStatus(status); res.setContentType(MediaType.APPLICATION_JSON_VALUE); res.setCharacterEncoding("UTF-8");
        res.setHeader("Cache-Control", "no-store");
        if (status == 401) res.setHeader("WWW-Authenticate", "Bearer");
        json.writeValue(res.getOutputStream(), new ApiError(code, message, (String)req.getAttribute(RequestIdFilter.ATTRIBUTE)));
    }
}
