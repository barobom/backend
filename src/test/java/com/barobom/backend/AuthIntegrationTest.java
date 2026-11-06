package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.security.HospitalAccess;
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
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.*;

/** Exercises real database constraints, signed tokens, and hospital tenant boundaries without printing credentials. */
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
    private String email() { return UUID.randomUUID() + "@example.invalid"; }
    private MockHttpServletRequestBuilder body(String route, Map<String, ?> value) throws Exception {
        return post(route).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(value));
    }
    private Map<String,String> signup(String email) { return Map.of("email",email,"password",PASSWORD,"name","가상 환자"); }
    private String patientToken() throws Exception {
        String email = email();
        mvc.perform(body("/api/v1/auth/signup", signup(email))).andExpect(status().isCreated());
        MvcResult result = mvc.perform(body("/api/v1/auth/login", Map.of("email",email,"password",PASSWORD)))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).path("accessToken").asText();
    }
    private String signed(String role, String hospital, String audience, Instant expires) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer("barobom-api").audience(List.of(audience))
                .subject(UUID.randomUUID().toString()).issuedAt(Instant.now().minusSeconds(1000))
                .expiresAt(expires).claim("role",role);
        if (hospital != null) claims.claim("hospital_id",hospital);
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims.build())).getTokenValue();
    }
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
    @Test void cannotGrantHospitalRoleAtSignup() throws Exception {
        Map<String,String> request=new HashMap<>(signup(email()));
        request.put("role","HOSPITAL_ADMIN"); request.put("hospitalId",UUID.randomUUID().toString());
        mvc.perform(body("/api/v1/auth/signup",request)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("PATIENT")).andExpect(jsonPath("$.hospitalId").isEmpty());
    }
    @Test void rejectsCaseInsensitiveDuplicates() throws Exception {
        String email=email();
        mvc.perform(body("/api/v1/auth/signup",signup(email))).andExpect(status().isCreated());
        mvc.perform(body("/api/v1/auth/signup",signup(email.toUpperCase(Locale.ROOT))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_EXISTS"));
    }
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
    @Test void rejectsInvalidPasswordByteLengthAndMalformedBody() throws Exception {
        Map<String,String> input=new HashMap<>(signup(email())); input.put("password","가".repeat(25));
        mvc.perform(body("/api/v1/auth/signup",input)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
    @Test void wrongAndUnknownCredentialsHaveSamePublicError() throws Exception {
        String email=email(); mvc.perform(body("/api/v1/auth/signup",signup(email))).andExpect(status().isCreated());
        for(String value:List.of(email,email())) {
            mvc.perform(body("/api/v1/auth/login",Map.of("email",value,"password","incorrect-password")))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }
    }
    @Test void requiresAuthenticationAndRejectsMalformedToken() throws Exception {
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.requestId").isNotEmpty());
        mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer invalid"))
                .andExpect(status().isUnauthorized());
    }
    @Test void rejectsExpiredOrWrongAudienceSignedTokens() throws Exception {
        for(String token:List.of(signed("PATIENT",null,"wrong-audience",Instant.now().plusSeconds(100)),
                signed("PATIENT",null,"barobom-client",Instant.now().minusSeconds(120)))) {
            mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
        }
    }
    @Test void hospitalNeedsBothRoleAndMatchingHospital() throws Exception {
        UUID own=UUID.randomUUID();
        mvc.perform(get("/api/v1/hospital/"+own+"/scope-check").header("Authorization","Bearer "+patientToken()))
                .andExpect(status().isForbidden());
        String token=signed("HOSPITAL_ADMIN",own.toString(),"barobom-client",Instant.now().plusSeconds(100));
        mvc.perform(get("/api/v1/hospital/"+own+"/scope-check").header("Authorization","Bearer "+token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/hospital/"+UUID.randomUUID()+"/scope-check").header("Authorization","Bearer "+token))
                .andExpect(status().isForbidden());
    }
    @Test void restrictsCorsAndExposesSwagger() throws Exception {
        mvc.perform(options("/api/v1/auth/login").header("Origin","http://localhost:5173")
                .header("Access-Control-Request-Method","POST")).andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin","http://localhost:5173"));
        mvc.perform(options("/api/v1/auth/login").header("Origin","https://untrusted.example.invalid")
                .header("Access-Control-Request-Method","POST")).andExpect(status().isForbidden());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andExpect(jsonPath("$.paths['/api/v1/auth/signup']").exists());
    }
    @Test void documentsBearerAndReturnsSafeProtocolErrors() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/auth/me'].get.security[0].bearerAuth").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/signup'].post.responses['409']").exists());
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.TEXT_PLAIN).content("invalid"))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        mvc.perform(put("/api/v1/auth/signup").header("Authorization","Bearer "+patientToken()))
                .andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }
    @Test void exposesDraftWithoutRegisteringBusinessRoutes() throws Exception {
        MvcResult response=mvc.perform(get("/contracts/mvp-openapi-draft.json")).andExpect(status().isOk()).andReturn();
        JsonNode contract=json.readTree(response.getResponse().getContentAsByteArray());
        assertThat(contract.path("servers").get(0).path("url").asText().endsWith(".invalid")).isTrue();
        var paths=contract.path("paths").fields();
        while(paths.hasNext()) {
            var path=paths.next();
            assertThat(mappings.getHandlerMethods().keySet().stream()
                    .anyMatch(mapping->mapping.getPatternValues().contains(path.getKey()))).isFalse();
            for(JsonNode operation:path.getValue()) assertThat(operation.path("x-implementation-status").asText()).isEqualTo("PLANNED");
        }
    }
    @TestConfiguration static class ScopeConfig {
        @Bean ScopeController scopeController(HospitalAccess access) { return new ScopeController(access); }
    }
    /** Test-only route probes the production guard without publishing a placeholder business endpoint. */
    @RestController static class ScopeController {
        private final HospitalAccess access;
        ScopeController(HospitalAccess access) { this.access=access; }
        @GetMapping("/api/v1/hospital/{hospitalId}/scope-check")
        Map<String,String> scope(@PathVariable UUID hospitalId,@AuthenticationPrincipal Jwt jwt) {
            access.requireOwnHospital(jwt,hospitalId); return Map.of("status","allowed");
        }
    }
}
