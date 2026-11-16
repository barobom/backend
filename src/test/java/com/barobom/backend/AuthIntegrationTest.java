package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.security.HospitalAccess;
import com.barobom.backend.security.AccountAuthenticationToken;
import com.fasterxml.jackson.databind.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.*;

/** 실제 DB와 서명 토큰으로 기존 인증·입력 검증·공개 API 동작을 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Import(AuthIntegrationTest.ScopeConfig.class)
class AuthIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtEncoder encoder;
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping mappings;
    private static final String PASSWORD = UUID.randomUUID().toString();
    /** 테스트마다 중복되지 않는 가상 이메일을 만든다. */
    private String email() { return UUID.randomUUID() + "@example.invalid"; }
    /** 객체를 JSON 요청으로 변환한다. */
    private MockHttpServletRequestBuilder body(String route, Map<String, ?> value) throws Exception {
        return post(route).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(value));
    }
    /** 연락처와 필수 동의를 포함한 환자 가입 요청을 만든다. */
    private Map<String,Object> signup(String email) {
        return Map.of("email", email, "password", PASSWORD, "name", "가상 환자", "phoneNumber", "01000000000",
                "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1"));
    }
    /** 가상 환자를 가입·로그인시켜 실제 발급 토큰을 얻는다. */
    private String patientToken() throws Exception {
        String email = email();
        mvc.perform(body("/api/v1/auth/signup", signup(email))).andExpect(status().isCreated());
        MvcResult result = mvc.perform(body("/api/v1/auth/login", Map.of("email",email,"password",PASSWORD)))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).path("accessToken").asText();
    }
    /** 없는 계정의 토큰으로 잘못된 인증 정보가 거절되는지 확인할 서명 토큰을 만든다. */
    private String signed(String role, String hospital, String audience, Instant expires) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer("barobom-api").audience(List.of(audience))
                .subject(UUID.randomUUID().toString()).issuedAt(Instant.now().minusSeconds(1000))
                .expiresAt(expires).claim("role",role);
        if (hospital != null) claims.claim("hospital_id",hospital);
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims.build())).getTokenValue();
    }
    /** 기존 가입·로그인·내 정보 응답과 비밀번호 해시 저장을 확인한다. */
    @Test void registersAndLogsInWithoutLeakingCredentials() throws Exception {
        String email=email();
        mvc.perform(body("/api/v1/auth/signup",signup(email)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("PATIENT"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist()).andExpect(jsonPath("$.password").doesNotExist());
        MvcResult result=mvc.perform(body("/api/v1/auth/login",Map.of("email",email.toUpperCase(Locale.ROOT),"password",PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.expiresIn").value(900)).andReturn();
        String token=json.readTree(result.getResponse().getContentAsByteArray()).path("accessToken").asText();
        mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer "+token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));
        String hash=jdbc.queryForObject("select password_hash from barobom.user_accounts where email=?",String.class,email);
        assertThat(hash != null && hash.startsWith("$2a$12$") && !hash.equals(PASSWORD)).isTrue();
    }
    /** 환자 가입 요청으로 병원 권한을 얻을 수 없는지 확인한다. */
    @Test void cannotGrantHospitalRoleAtSignup() throws Exception {
        Map<String,Object> request=new HashMap<>(signup(email()));
        request.put("role","HOSPITAL_ADMIN"); request.put("hospitalId",UUID.randomUUID().toString());
        mvc.perform(body("/api/v1/auth/signup",request)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("PATIENT")).andExpect(jsonPath("$.hospitalId").isEmpty());
    }
    /** 이메일 대소문자가 달라도 중복 가입을 차단하는지 확인한다. */
    @Test void rejectsCaseInsensitiveDuplicates() throws Exception {
        String email=email();
        mvc.perform(body("/api/v1/auth/signup",signup(email))).andExpect(status().isCreated());
        mvc.perform(body("/api/v1/auth/signup",signup(email.toUpperCase(Locale.ROOT))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_EXISTS"));
    }
    /** 같은 이메일로 동시에 가입해도 계정 하나만 생성되는지 확인한다. */
    @Test void concurrentSignupCreatesExactlyOneAccount() throws Exception {
        String email=email();
        ExecutorService pool=Executors.newFixedThreadPool(2);
        CountDownLatch start=new CountDownLatch(1);
        try {
            Callable<Integer> task=()->{ start.await(); return mvc.perform(body("/api/v1/auth/signup",signup(email))).andReturn().getResponse().getStatus(); };
            Future<Integer> one=pool.submit(task),two=pool.submit(task); start.countDown();
            assertThat(List.of(one.get(15,TimeUnit.SECONDS),two.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(201,409);
            assertThat(jdbc.queryForObject("select count(*) from barobom.user_accounts where email=?",Integer.class,email)).isEqualTo(1);
        } finally { pool.shutdownNow(); }
    }
    /** 잘못된 비밀번호 길이와 JSON 입력을 차단하는지 확인한다. */
    @Test void rejectsInvalidPasswordByteLengthAndMalformedBody() throws Exception {
        Map<String,Object> input=new HashMap<>(signup(email())); input.put("password","가".repeat(25));
        mvc.perform(body("/api/v1/auth/signup",input)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
    /** 없는 이메일과 틀린 비밀번호에 같은 오류를 반환하는지 확인한다. */
    @Test void wrongAndUnknownCredentialsHaveSamePublicError() throws Exception {
        String email=email(); mvc.perform(body("/api/v1/auth/signup",signup(email))).andExpect(status().isCreated());
        for(String value:List.of(email,email())) {
            mvc.perform(body("/api/v1/auth/login",Map.of("email",value,"password","incorrect-password")))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }
    }
    /** 미로그인 요청과 잘못된 토큰을 거절하는지 확인한다. */
    @Test void requiresAuthenticationAndRejectsMalformedToken() throws Exception {
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.requestId").isNotEmpty());
        mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer invalid"))
                .andExpect(status().isUnauthorized());
    }
    /** 만료되거나 발급 대상이 다른 토큰을 거절하는지 확인한다. */
    @Test void rejectsExpiredOrWrongAudienceSignedTokens() throws Exception {
        for(String token:List.of(signed("PATIENT",null,"wrong-audience",Instant.now().plusSeconds(100)),
                signed("PATIENT",null,"barobom-client",Instant.now().minusSeconds(120)))) {
            mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
        }
    }
    /** 병원 권한이 적혀 있어도 실제 DB 계정이 없으면 인증을 거절한다. */
    @Test void rejectsHospitalClaimsWithoutDatabaseAccount() throws Exception {
        UUID own=UUID.randomUUID();
        mvc.perform(get("/api/v1/hospital/"+own+"/scope-check").header("Authorization","Bearer "+patientToken()))
                .andExpect(status().isForbidden());
        String token=signed("HOSPITAL_ADMIN",own.toString(),"barobom-client",Instant.now().plusSeconds(100));
        mvc.perform(get("/api/v1/hospital/"+own+"/scope-check").header("Authorization","Bearer "+token))
                .andExpect(status().isUnauthorized());
    }
    /** 허용한 프론트 출처만 연결하고 Swagger를 공개하는지 확인한다. */
    @Test void restrictsCorsAndExposesSwagger() throws Exception {
        mvc.perform(options("/api/v1/auth/login").header("Origin","http://localhost:5173")
                .header("Access-Control-Request-Method","POST")).andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin","http://localhost:5173"));
        mvc.perform(options("/api/v1/auth/login").header("Origin","https://untrusted.example.invalid")
                .header("Access-Control-Request-Method","POST")).andExpect(status().isForbidden());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andExpect(jsonPath("$.paths['/api/v1/auth/signup']").exists());
    }
    /** Swagger 인증 설명과 요청 형식 오류 응답을 확인한다. */
    @Test void documentsBearerAndReturnsSafeProtocolErrors() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/auth/me'].get.security[0].bearerAuth").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/signup'].post.responses['409']").exists());
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.TEXT_PLAIN).content("invalid"))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        mvc.perform(put("/api/v1/auth/signup").header("Authorization","Bearer "+patientToken()))
                .andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }
    /** 초안의 PLANNED operation은 실제 경로로 등록되지 않고, IMPLEMENTED operation은 같은 메서드·경로로 등록됐는지 확인한다. */
    @Test void exposesDraftWithoutRegisteringBusinessRoutes() throws Exception {
        MvcResult response=mvc.perform(get("/contracts/mvp-openapi-draft.json")).andExpect(status().isOk()).andReturn();
        JsonNode contract=json.readTree(response.getResponse().getContentAsByteArray());
        assertThat(contract.path("servers").get(0).path("url").asText().endsWith(".invalid")).isTrue();
        var paths=contract.path("paths").fields();
        while(paths.hasNext()) {
            var path=paths.next();
            var operations=path.getValue().fields();
            while(operations.hasNext()) {
                var operation=operations.next();
                String state=operation.getValue().path("x-implementation-status").asText();
                assertThat(state).isIn("PLANNED","IMPLEMENTED");
                boolean registered=mappings.getHandlerMethods().keySet().stream()
                        .anyMatch(mapping->mapping.getPatternValues().contains(path.getKey())
                                && mapping.getMethodsCondition().getMethods().stream()
                                        .anyMatch(method->method.name().equalsIgnoreCase(operation.getKey())));
                assertThat(registered).as(operation.getKey()+" "+path.getKey()).isEqualTo(state.equals("IMPLEMENTED"));
            }
        }
    }
    /** 병원 소속 검사만 확인할 테스트 전용 경로를 구성한다. */
    @TestConfiguration static class ScopeConfig {
        /** 실제 소속 검사 기능을 테스트 컨트롤러에 연결한다. */
        @Bean ScopeController scopeController(HospitalAccess access) { return new ScopeController(access); }
    }
    /** 운영 서버에는 없는 테스트 전용 병원 소속 확인 경로다. */
    @RestController static class ScopeController {
        private final HospitalAccess access;
        /** 병원 소속 검사 기능을 연결한다. */
        ScopeController(HospitalAccess access) { this.access=access; }
        /** 요청자가 현재 승인된 소속 병원에 접근하는지 확인한다. */
        @GetMapping("/api/v1/hospital/{hospitalId}/scope-check")
        Map<String,String> scope(@PathVariable UUID hospitalId,AccountAuthenticationToken authentication) {
            access.requireOwnHospital(authentication,hospitalId); return Map.of("status","allowed");
        }
    }
}
