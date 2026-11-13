package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.*;
import com.fasterxml.jackson.databind.*;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 실제 MySQL과 HTTP 요청으로 환자 연락처·필수 동의·기존 계정 호환성을 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class PatientSignupIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired PasswordEncoder passwords;
    private static final String PASSWORD = UUID.randomUUID().toString();

    /** 테스트마다 중복되지 않는 가상 이메일을 만든다. */
    private String email() { return UUID.randomUUID() + "@example.invalid"; }

    /** 현재 개발용 안내 버전에 대한 필수 동의 요청을 만든다. */
    private Map<String, Object> agreements() {
        return new HashMap<>(Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1"));
    }

    /** 전화번호와 동의를 포함한 정상 환자 가입 요청을 만든다. */
    private Map<String, Object> signup(String email) {
        return new HashMap<>(Map.of("email", email, "password", PASSWORD, "name", "가상 환자",
                "phoneNumber", "01000000000", "agreements", agreements()));
    }

    /** 회원가입을 요청하고 저장 전 검증 실패 시 계정이 생기지 않았는지 확인한다. */
    private void rejects(String email, Map<String, Object> input, String code) throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(input)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
        assertThat(jdbc.queryForObject("select count(*) from barobom.user_accounts where email=?", Integer.class, email)).isZero();
    }

    /** 전화번호 표현과 관계없이 연락처·이름·이메일이 정규화되어 저장되는지 확인한다. */
    @ParameterizedTest
    @ValueSource(strings = {"01000000000", "010-0000-0000", " 010-0000-0000 "})
    void storesNormalizedContactAndRequiredAgreements(String phone) throws Exception {
        // 1. 앞뒤 공백과 이메일 대소문자가 포함된 가입 정보를 준비한다.
        String email = email();
        Map<String, Object> input = signup(" " + email.toUpperCase(Locale.ROOT) + " ");
        input.put("name", " 가상 환자 ");
        input.put("phoneNumber", phone);
        Instant before = Instant.now().minusSeconds(1);
        // 2. 가입 응답에는 연락처만 포함하고 비밀번호·동의 기록은 노출하지 않는다.
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(input)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.phoneNumber").value("01000000000"))
                .andExpect(jsonPath("$.email").value(email)).andExpect(jsonPath("$.name").value("가상 환자"))
                .andExpect(jsonPath("$.role").value("PATIENT")).andExpect(jsonPath("$.hospitalId").isEmpty())
                .andExpect(jsonPath("$.passwordHash").doesNotExist()).andExpect(jsonPath("$.agreements").doesNotExist());
        // 3. 실제 DB에 현재 버전과 서버의 같은 동의 시각이 저장됐는지 확인한다.
        UserAccount account = accounts.findByEmail(email).orElseThrow();
        assertThat(account.getPhoneNumber()).isEqualTo("01000000000");
        assertThat(account.getTermsVersion()).isEqualTo("v1");
        assertThat(account.getPrivacyVersion()).isEqualTo("v1");
        assertThat(account.getTermsAgreedAt()).isBetween(before, Instant.now().plusSeconds(1));
        assertThat(account.getPrivacyAgreedAt()).isEqualTo(account.getTermsAgreedAt());
        // 4. 로그인한 본인의 내 정보에도 정규화한 연락처가 표시되는지 확인한다.
        byte[] response = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String token = json.readTree(response).path("accessToken").asText();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.phoneNumber").value("01000000000"));
    }

    /** 국내 휴대전화 형식이 아닌 입력은 계정을 저장하기 전에 거절한다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "0101234567", "010123456789", "01112345678", "010 1234 5678",
            "+821012345678", "010-12345678", "010-1234-567a", "０１０１２３４５６７８"})
    void rejectsInvalidPhone(String phone) throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        input.put("phoneNumber", phone);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 연락처·동의 객체와 동의의 각 필수 항목을 생략할 수 없는지 확인한다. */
    @ParameterizedTest
    @ValueSource(strings = {"phoneNumber", "agreements", "agreements.termsAgreed", "agreements.termsVersion",
            "agreements.privacyAgreed", "agreements.privacyVersion"})
    void rejectsMissingRequiredField(String field) throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        if (field.startsWith("agreements.")) {
            Map<String, Object> agreements = agreements();
            agreements.remove(field.substring("agreements.".length()));
            input.put("agreements", agreements);
        } else input.remove(field);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 필수 항목을 명시적으로 null로 보내도 가입되지 않는지 확인한다. */
    @ParameterizedTest
    @ValueSource(strings = {"phoneNumber", "agreements", "agreements.termsAgreed", "agreements.termsVersion",
            "agreements.privacyAgreed", "agreements.privacyVersion"})
    void rejectsNullRequiredField(String field) throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        if (field.startsWith("agreements.")) {
            Map<String, Object> agreements = agreements();
            agreements.put(field.substring("agreements.".length()), null);
            input.put("agreements", agreements);
        } else input.put(field, null);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 두 필수 동의 중 하나라도 거부하면 가입되지 않는지 확인한다. */
    @ParameterizedTest
    @ValueSource(strings = {"termsAgreed", "privacyAgreed"})
    void rejectsDeclinedAgreement(String field) throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        Map<String, Object> agreements = agreements();
        agreements.put(field, false);
        input.put("agreements", agreements);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 빈 값·긴 값·현재와 다른 동의 버전을 구분해 검증할 사례를 제공한다. */
    static Stream<Arguments> invalidVersions() {
        return Stream.of("termsVersion", "privacyVersion").flatMap(field -> Stream.of(
                Arguments.of(field, "", "INVALID_REQUEST"), Arguments.of(field, " ", "INVALID_REQUEST"),
                Arguments.of(field, "x".repeat(31), "INVALID_REQUEST"),
                Arguments.of(field, "v0", "AGREEMENT_VERSION_MISMATCH"),
                Arguments.of(field, "v2", "AGREEMENT_VERSION_MISMATCH")));
    }

    /** 사용자가 확인한 안내 버전이 올바르지 않으면 가입을 막는다. */
    @ParameterizedTest
    @MethodSource("invalidVersions")
    void rejectsInvalidAgreementVersion(String field, String value, String code) throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        Map<String, Object> agreements = agreements();
        agreements.put(field, value);
        input.put("agreements", agreements);
        rejects(email, input, code);
    }

    /** 같은 전화번호를 사용하는 다른 이메일의 환자도 가입할 수 있는지 확인한다. */
    @Test void allowsSharedPhoneWithoutTreatingItAsIdentityVerification() throws Exception {
        String first = email(), second = email();
        for (String email : List.of(first, second)) {
            mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(signup(email)))).andExpect(status().isCreated());
        }
        assertThat(jdbc.queryForObject("select count(*) from barobom.user_accounts where email in (?,?) and phone_number=?",
                Integer.class, first, second, "01000000000")).isEqualTo(2);
    }

    /** 클라이언트가 보낸 권한과 동의 시각 대신 서버가 정한 값이 저장되는지 확인한다. */
    @Test void ignoresClientRoleAndAgreementTimestamps() throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        input.put("role", "SYSTEM_ADMIN");
        input.put("hospitalId", UUID.randomUUID().toString());
        Map<String, Object> agreements = agreements();
        agreements.put("termsAgreedAt", "2000-01-01T00:00:00Z");
        agreements.put("privacyAgreedAt", "2000-01-01T00:00:00Z");
        input.put("agreements", agreements);
        Instant before = Instant.now().minusSeconds(1);
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(input)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("PATIENT"));
        UserAccount account = accounts.findByEmail(email).orElseThrow();
        assertThat(account.getHospitalId()).isNull();
        assertThat(account.getTermsAgreedAt()).isBetween(before, Instant.now().plusSeconds(1));
        assertThat(account.getPrivacyAgreedAt()).isEqualTo(account.getTermsAgreedAt());
    }

    /** 중복 가입 시도 때문에 기존 회원의 연락처·동의 정보가 덮어써지지 않는지 확인한다. */
    @Test void duplicateSignupDoesNotOverwriteExistingAgreement() throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(input)))
                .andExpect(status().isCreated());
        UserAccount before = accounts.findByEmail(email).orElseThrow();
        input.put("phoneNumber", "01099999999");
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(input)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_EXISTS"));
        UserAccount after = accounts.findByEmail(email).orElseThrow();
        assertThat(after.getId()).isEqualTo(before.getId());
        assertThat(after.getPhoneNumber()).isEqualTo(before.getPhoneNumber());
        assertThat(after.getTermsAgreedAt()).isEqualTo(before.getTermsAgreedAt());
        assertThat(after.getPrivacyAgreedAt()).isEqualTo(before.getPrivacyAgreedAt());
    }

    /** 기존 계정의 빈 연락처·동의 기록을 채우지 않고도 로그인할 수 있는지 확인한다. */
    @Test void legacyAccountCanStillLoginWithoutInventedConsent() throws Exception {
        // 1. 변경 전 형식의 가상 계정을 테스트 DB에 준비한다.
        String email = email();
        jdbc.update("insert into barobom.user_accounts (id,email,password_hash,name,role) values (?,?,?,?,?)",
                UUID.randomUUID().toString(), email, passwords.encode(PASSWORD), "기존 가상 환자", "PATIENT");
        // 2. 새 회원가입 요청을 강요하지 않고 기존 로그인과 내 정보 조회를 허용한다.
        byte[] response = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + json.readTree(response).path("accessToken").asText()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.phoneNumber").isEmpty());
        // 3. 실제 동의가 없는 기존 기록은 그대로 비어 있어야 한다.
        UserAccount account = accounts.findByEmail(email).orElseThrow();
        assertThat(account.getPhoneNumber()).isNull();
        assertThat(account.getTermsVersion()).isNull();
        assertThat(account.getTermsAgreedAt()).isNull();
        assertThat(account.getPrivacyVersion()).isNull();
        assertThat(account.getPrivacyAgreedAt()).isNull();
    }

    /** 표시용 입력을 정리할 때 비밀번호의 공백까지 바꾸지 않는지 확인한다. */
    @Test void doesNotTrimPassword() throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        input.put("password", " " + PASSWORD + " ");
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(input)))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", " " + PASSWORD + " ")))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD)))).andExpect(status().isUnauthorized());
    }

    /** 이름·이메일은 공백 제거 후에도 필수 값이어야 하는지 확인한다. */
    @ParameterizedTest
    @ValueSource(strings = {"name", "email"})
    void rejectsBlankIdentityField(String field) throws Exception {
        String email = email();
        Map<String, Object> input = signup(email);
        input.put(field, "   ");
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 로그인 없이 현재 안내 버전을 확인하고 Swagger에서 필수 입력을 알 수 있는지 검증한다. */
    @Test void exposesCurrentPolicyAndRequiredFieldsInSwagger() throws Exception {
        mvc.perform(get("/api/v1/auth/signup-policy")).andExpect(status().isOk())
                .andExpect(jsonPath("$.termsVersion").value("v1")).andExpect(jsonPath("$.privacyVersion").value("v1"));
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/auth/signup-policy'].get").exists())
                .andExpect(jsonPath("$.components.schemas.Signup.required", hasItems("phoneNumber", "agreements")))
                .andExpect(jsonPath("$.components.schemas.Agreements.required", hasItems("termsAgreed", "termsVersion", "privacyAgreed", "privacyVersion")));
    }
}
