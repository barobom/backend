package com.barobom.backend;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.admin.patient.*;
import com.barobom.backend.auth.*;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.security.*;
import com.fasterxml.jackson.databind.*;
import io.swagger.v3.oas.annotations.Hidden;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.springframework.web.bind.annotation.*;

/** 실제 MySQL·로그인·관리 API로 환자 검색·마스킹·정지·해제와 기존 토큰의 권한을 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Import(PatientManagementIntegrationTest.ScopeConfiguration.class)
class PatientManagementIntegrationTest {
    private static final String PATH = "/api/v1/admin/patients";
    private static final String PASSWORD = UUID.randomUUID().toString();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired AccountProfileService profiles;
    @Autowired PatientManagementService management;
    // 롤백 실험에서 한 번만 저장을 실패시키며 나머지는 실제 MySQL을 사용한다.
    @MockitoSpyBean UserAccountRepository accounts;

    /** 테스트용 계정 식별자와 이메일이다. */
    private record Account(UUID id, String email) { }

    /** 공개 관리자 가입 없이 테스트 DB에만 역할을 준비한다. */
    private Account account(Role role) { return account(role, "가상 사용자", UUID.randomUUID() + "@example.invalid"); }

    /** 검색·마스킹 검증용 이름과 이메일을 지정해 가상 계정을 만든다. */
    private Account account(Role role, String name, String email) {
        // 실제 가입 서비스와 동일하게 이메일 소문자 규칙을 지켜 가상 데이터를 준비한다.
        String normalizedEmail = email.strip().toLowerCase(Locale.ROOT);
        var value = accounts.saveAndFlush(UserAccount.patient(normalizedEmail, passwords.encode(PASSWORD), name, "01000000000", "v1", "v1", Instant.now()));
        if (role != Role.PATIENT) jdbc.update("update barobom.user_accounts set role=? where id=?", role.name(), value.getId().toString());
        return new Account(value.getId(), normalizedEmail);
    }

    /** 실제 환자 가입 API로 신규 환자를 만들며 상태 입력으로 권한을 바꿀 수 없는지 확인한다. */
    private Account signup() throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        JsonNode result = body(mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of(
                "email", email, "password", PASSWORD, "name", "가상 신규 환자", "phoneNumber", "01000000000", "accountStatus", "SUSPENDED",
                "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1")))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.accountStatus").value("ACTIVE")));
        return new Account(UUID.fromString(result.path("id").asText()), email);
    }

    /** 실제 공통 로그인 결과를 읽고 토큰은 메모리에만 보관한다. */
    private JsonNode loginResult(String email) throws Exception {
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD)))).andExpect(status().isOk()));
    }

    /** 공통 로그인 토큰을 반환한다. */
    private String login(Account account) throws Exception { return loginResult(account.email()).path("accessToken").asText(); }

    /** 응답 JSON만 읽으며 실패 시 전체 요청·응답은 출력하지 않는다. */
    private JsonNode body(ResultActions result) throws Exception { return json.readTree(result.andReturn().getResponse().getContentAsByteArray()); }

    /** 환자 이용 상태 변경 API를 호출한다. */
    private ResultActions change(UUID id, String token, String next) throws Exception {
        return mvc.perform(patch(PATH + "/" + id + "/status").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("status", next))));
    }

    /** 환자 전용 경로와 역할을 지정하지 않은 비공개 경로를 같은 토큰으로 검사한다. */
    private void assertServiceAccess(String token, boolean allowed) throws Exception {
        for (String path : List.of("/api/v1/patient/member-scope-check", "/api/v1/member-private-check")) {
            var result = mvc.perform(get(path).header("Authorization", "Bearer " + token));
            if (allowed) result.andExpect(status().isOk());
            else result.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        }
    }

    /** 실제 가입부터 정지·재로그인·해제까지 같은 토큰의 접근과 상태 안내를 확인한다. */
    @Test void suspendsAndResumesPatientWithExistingToken() throws Exception {
        // 1. 실제 가입·로그인한 환자는 ACTIVE이며 자기 역할의 경로에 접근한다.
        Account patient = signup(), admin = account(Role.SYSTEM_ADMIN); String token = login(patient), adminToken = login(admin);
        assertServiceAccess(token, true);
        var beforeAccount = jdbc.queryForMap("select email,password_hash,name,role,hospital_id,phone_number,terms_version,terms_agreed_at,privacy_version,privacy_agreed_at,created_at from barobom.user_accounts where id=?", patient.id().toString());
        // 2. 임의로 보낸 처리자·시각 대신 서버 관리자와 현재 시각으로 정지한다.
        Instant before = Instant.now().minusSeconds(1);
        JsonNode suspended = body(mvc.perform(patch(PATH + "/" + patient.id() + "/status").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("status", "SUSPENDED", "statusChangedBy", patient.id(),
                        "statusChangedAt", "2000-01-01T00:00:00Z")))).andExpect(status().isOk()));
        assertThat(suspended.path("statusChangedBy").asText()).isEqualTo(admin.id().toString());
        assertThat(Instant.parse(suspended.path("statusChangedAt").asText())).isBetween(before, Instant.now().plusSeconds(1));
        assertServiceAccess(token, false);
        // 3. 정지 중 로그인·내 정보·공개 안내는 가능하고 재로그인으로 업무 차단을 우회하지 못한다.
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.accountStatus").value("SUSPENDED")).andExpect(jsonPath("$.role").value("PATIENT"))
                .andExpect(jsonPath("$.hospitalId").isEmpty()).andExpect(jsonPath("$.hospitalStatus").isEmpty());
        mvc.perform(get("/api/v1/auth/signup-policy").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        JsonNode relogin = loginResult(patient.email()); assertThat(relogin.path("accountStatus").asText()).isEqualTo("SUSPENDED");
        assertServiceAccess(relogin.path("accessToken").asText(), false);
        assertThat(body(change(patient.id(), login(account(Role.SYSTEM_ADMIN)), "SUSPENDED").andExpect(status().isOk()))).isEqualTo(suspended);
        // 4. 해제하면 같은 유효 토큰으로 접근하며 회원 정보·동의·가입일은 바뀌지 않는다.
        change(patient.id(), adminToken, "ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        assertServiceAccess(token, true);
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk()).andExpect(jsonPath("$.accountStatus").value("ACTIVE"));
        boolean preserved = jdbc.queryForMap("select email,password_hash,name,role,hospital_id,phone_number,terms_version,terms_agreed_at,privacy_version,privacy_agreed_at,created_at from barobom.user_accounts where id=?", patient.id().toString()).equals(beforeAccount);
        assertThat(preserved).as("상태 외 기존 가입 정보 보존; 원본 값 출력 없음").isTrue();
    }

    /** 역할을 지정하지 않은 비공개 경로도 미로그인 요청은 통과하지 못한다. */
    @Test void requiresAuthenticationForBothPrivatePaths() throws Exception {
        for (String path : List.of("/api/v1/patient/member-scope-check", "/api/v1/member-private-check"))
            mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 이름 또는 이메일 검색이 환자 역할 안에만 적용되고 결과가 마스킹되는지 확인한다. */
    @Test void searchesOnlyPatientsByNameOrEmailAndMasksContacts() throws Exception {
        String prefix = UUID.randomUUID().toString(), token = login(account(Role.SYSTEM_ADMIN));
        Account byName = account(Role.PATIENT, prefix + "가상 환자", UUID.randomUUID() + "@example.invalid");
        Account byEmail = account(Role.PATIENT, "다른 가상 환자", prefix + "@example.invalid");
        account(Role.SYSTEM_ADMIN, prefix, prefix + "admin@example.invalid");
        account(Role.HOSPITAL_ADMIN, prefix, prefix + "hospital@example.invalid");
        JsonNode result = body(mvc.perform(get(PATH).param("keyword", " " + prefix + " ").header("Authorization", "Bearer " + token)).andExpect(status().isOk()));
        assertThat(result.path("totalElements").asInt()).isEqualTo(2);
        Set<String> ids = new HashSet<>();
        for (JsonNode item : result.path("items")) {
            ids.add(item.path("id").asText());
            Set<String> fields = new HashSet<>(); item.fieldNames().forEachRemaining(fields::add);
            assertThat(fields).containsExactlyInAnyOrder("id", "name", "maskedEmail", "maskedPhoneNumber", "joinedAt", "reservationCount", "status");
            assertThat(item.path("maskedEmail").asText()).contains("***").endsWith("@example.invalid");
            assertThat(item.path("maskedPhoneNumber").asText()).isEqualTo("010-****-0000");
            assertThat(item.path("reservationCount").asLong()).as("예약이 없는 환자는 0회").isZero();
        }
        assertThat(ids).containsExactlyInAnyOrder(byName.id().toString(), byEmail.id().toString());
        mvc.perform(get(PATH).param("keyword", byEmail.email().toUpperCase(Locale.ROOT)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].id").value(byEmail.id().toString()));
    }

    /** 같은 가입 시각의 순서·전체 건수·빈 페이지·정지 환자 포함을 확인한다. */
    @Test void paginatesDeterministicallyAndIncludesSuspendedPatients() throws Exception {
        String prefix = UUID.randomUUID().toString(), token = login(account(Role.SYSTEM_ADMIN));
        List<Account> values = new ArrayList<>();
        for (int i = 0; i < 3; i++) values.add(account(Role.PATIENT, prefix + i, UUID.randomUUID() + "@example.invalid"));
        for (Account value : values) jdbc.update("update barobom.user_accounts set created_at='2030-01-01 00:00:00' where id=?", value.id().toString());
        change(values.get(0).id(), token, "SUSPENDED").andExpect(status().isOk());
        var expected = jdbc.queryForList("select id from barobom.user_accounts where name like ? and role='PATIENT' order by created_at desc,id desc", String.class, prefix + "%");
        for (int page = 0; page <= 3; page++) {
            var result = mvc.perform(get(PATH).param("keyword", prefix).param("page", "" + page).param("size", "1").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.hasNext").value(page < 2));
            if (page < 3) result.andExpect(jsonPath("$.items[0].id").value(expected.get(page))); else result.andExpect(jsonPath("$.items").isEmpty());
        }
        mvc.perform(get(PATH).param("keyword", " ").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(jdbc.queryForObject("select count(*) from barobom.user_accounts where role='PATIENT'", Long.class)));
    }

    /** LIKE 특수문자와 SQL처럼 보이는 문자열을 이름·이메일에서 모두 글자 그대로 검색한다. */
    @ParameterizedTest @ValueSource(strings = {"%", "_", "!", "\\", "' OR '1'='1"})
    void searchesSpecialCharactersLiterally(String character) throws Exception {
        String prefix = UUID.randomUUID().toString(), keyword = prefix + character, token = login(account(Role.SYSTEM_ADMIN));
        account(Role.PATIENT, keyword + "환자", UUID.randomUUID() + "@example.invalid");
        account(Role.PATIENT, "다른 환자", keyword + "@example.invalid");
        account(Role.PATIENT, prefix + "X환자", prefix + "X@example.invalid");
        mvc.perform(get(PATH).param("keyword", keyword).header("Authorization", "Bearer " + token)).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2));
    }

    /** 이메일 아이디가 짧아도 전체 원문을 노출하지 않으며 유니코드 글자를 깨뜨리지 않는다. */
    @ParameterizedTest @CsvSource({"a,***", "ab,a***", "abc,a***c", "abcd,ab***d", "user1,us***1", "한글이름,한글***름"})
    void masksEmailAccordingToLocalPartLength(String local, String masked) throws Exception {
        String domain = UUID.randomUUID() + ".example.invalid", name = UUID.randomUUID().toString(), token = login(account(Role.SYSTEM_ADMIN));
        account(Role.PATIENT, name, local + "@" + domain);
        mvc.perform(get(PATH).param("keyword", name).header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].maskedEmail").value(masked + "@" + domain));
    }

    /** 기존 연락처가 없거나 지원 형식 밖이면 원문을 그대로 노출하지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"missing", "unsupported", "hyphen"})
    void hidesUnsupportedLegacyContactWithoutChangingStoredValues(String scenario) throws Exception {
        String name = UUID.randomUUID().toString(), token = login(account(Role.SYSTEM_ADMIN)); Account patient = account(Role.PATIENT, name, UUID.randomUUID() + "@example.invalid");
        String phone = scenario.equals("missing") ? null : scenario.equals("unsupported") ? "legacy-contact" : "010-0000-0000";
        jdbc.update("update barobom.user_accounts set phone_number=?,email=? where id=?", phone, "legacy-" + patient.id(), patient.id().toString());
        var result = mvc.perform(get(PATH).param("keyword", name).header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].maskedEmail").isEmpty());
        if (scenario.equals("hyphen")) result.andExpect(jsonPath("$.items[0].maskedPhoneNumber").value("010-****-0000"));
        else result.andExpect(jsonPath("$.items[0].maskedPhoneNumber").isEmpty());
        assertThat(accounts.findById(patient.id()).orElseThrow().getPhoneNumber()).isEqualTo(phone);
    }

    /** 잘못된 검색·페이지 값은 DB 오류가 아닌 공통 입력 오류로 안내한다. */
    @ParameterizedTest @CsvSource({"page,-1", "page,abc", "page,2147483647", "size,0", "size,51", "size,abc", "keyword,LONG"})
    void rejectsInvalidQuery(String key, String value) throws Exception {
        mvc.perform(get(PATH).param(key, value.equals("LONG") ? "가".repeat(255) : value).header("Authorization", "Bearer " + login(account(Role.SYSTEM_ADMIN))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    /** 상태 누락·오타·숫자·깨진 JSON으로 회원 상태를 변경하지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"{}", "{\"status\":null}", "{\"status\":\"PENDING\"}", "{\"status\":\"active\"}", "{\"status\":0}", "{\"status\":1}", "{broken"})
    void rejectsInvalidStatusBody(String input) throws Exception {
        Account patient = account(Role.PATIENT);
        mvc.perform(patch(PATH + "/" + patient.id() + "/status").header("Authorization", "Bearer " + login(account(Role.SYSTEM_ADMIN)))
                .contentType(MediaType.APPLICATION_JSON).content(input)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(accounts.findById(patient.id()).orElseThrow().getStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    /** 미로그인·다른 환자·정지 환자·병원 계정은 두 관리자 API를 사용할 수 없다. */
    @ParameterizedTest @ValueSource(strings = {"anonymous", "PATIENT", "suspended", "HOSPITAL_ADMIN"})
    void restrictsBothAdminOperations(String role) throws Exception {
        Account target = account(Role.PATIENT); String token = null;
        if (!role.equals("anonymous")) {
            Account caller = account(role.equals("HOSPITAL_ADMIN") ? Role.HOSPITAL_ADMIN : Role.PATIENT); token = login(caller);
            if (role.equals("suspended")) change(caller.id(), login(account(Role.SYSTEM_ADMIN)), "SUSPENDED").andExpect(status().isOk());
        }
        for (boolean update : List.of(false, true)) {
            var request = update ? patch(PATH + "/" + target.id() + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SUSPENDED\"}") : get(PATH);
            if (token != null) request.header("Authorization", "Bearer " + token);
            mvc.perform(request).andExpect(token == null ? status().isUnauthorized() : status().isForbidden());
        }
        assertThat(accounts.findById(target.id()).orElseThrow().getStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    /** 병원·관리자·없는 계정을 환자 상태 변경 대상으로 다루지 않는다. */
    @Test void excludesNonPatientsAndDistinguishesMalformedId() throws Exception {
        Account admin = account(Role.SYSTEM_ADMIN), hospital = account(Role.HOSPITAL_ADMIN); String token = login(admin);
        for (UUID id : List.of(admin.id(), hospital.id(), UUID.randomUUID())) change(id, token, "SUSPENDED").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        mvc.perform(patch(PATH + "/invalid/status").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(accounts.findById(admin.id()).orElseThrow().getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(accounts.findById(hospital.id()).orElseThrow().getStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    /** 동일 상태의 재요청은 처음의 null 처리 기록도 유지한다. */
    @Test void preservesInitialActiveStateOnNoOp() throws Exception {
        Account patient = account(Role.PATIENT);
        change(patient.id(), login(account(Role.SYSTEM_ADMIN)), "ACTIVE").andExpect(status().isOk())
                .andExpect(jsonPath("$.statusChangedBy").isEmpty()).andExpect(jsonPath("$.statusChangedAt").isEmpty());
    }

    /** 상태 저장 실패가 회원 상태와 처리 기록을 모두 되돌리고 재시도 가능한지 확인한다. */
    @Test void rollsBackStatusAndMetadataOnWriteFailure() throws Exception {
        Account patient = account(Role.PATIENT); String token = login(account(Role.SYSTEM_ADMIN));
        try {
            doThrow(new DataIntegrityViolationException("controlled patient write failure")).when(accounts).saveAndFlush(any(UserAccount.class));
            change(patient.id(), token, "SUSPENDED").andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
        } finally { reset(accounts); }
        var restored = accounts.findById(patient.id()).orElseThrow();
        assertThat(restored.getStatus()).isEqualTo(AccountStatus.ACTIVE); assertThat(restored.getStatusChangedBy()).isNull(); assertThat(restored.getStatusChangedAt()).isNull();
        change(patient.id(), token, "SUSPENDED").andExpect(status().isOk());
    }

    /** 관리자 역할이 취소된 토큰과 예전 프로필 모두 회원 상태를 바꾸지 못한다. */
    @Test void rejectsRevokedAdministratorWithStaleProfile() throws Exception {
        Account patient = account(Role.PATIENT), admin = account(Role.SYSTEM_ADMIN); String token = login(admin);
        var earlier = profiles.findBySubject(admin.id().toString()).orElseThrow();
        jdbc.update("update barobom.user_accounts set role='PATIENT' where id=?", admin.id().toString());
        change(patient.id(), token, "SUSPENDED").andExpect(status().isForbidden());
        assertThatThrownBy(() -> management.changeStatus(earlier, patient.id(), new PatientManagementDtos.StatusChange(AccountStatus.SUSPENDED)))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.code()).isEqualTo("ACCESS_DENIED"));
        assertThat(accounts.findById(patient.id()).orElseThrow().getStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    /** 같은 상태·반대 상태의 경쟁 요청이 잠금 순서대로 일관된 상태와 기록을 남기는지 확인한다. */
    @ParameterizedTest @ValueSource(strings = {"SUSPENDED", "ACTIVE"})
    void serializesConcurrentPatientStatusChanges(String second) throws Exception {
        Account patient = account(Role.PATIENT); String firstToken = login(account(Role.SYSTEM_ADMIN)), secondToken = login(account(Role.SYSTEM_ADMIN));
        var start = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> { start.await(); return body(change(patient.id(), firstToken, "SUSPENDED").andExpect(status().isOk())); });
            var b = pool.submit(() -> { start.await(); return body(change(patient.id(), secondToken, second).andExpect(status().isOk())); });
            start.countDown(); JsonNode first = a.get(25, TimeUnit.SECONDS), other = b.get(25, TimeUnit.SECONDS);
            var stored = accounts.findById(patient.id()).orElseThrow();
            if (second.equals("SUSPENDED")) assertThat(first).isEqualTo(other);
            JsonNode expected = stored.getStatus() == AccountStatus.SUSPENDED ? first : other;
            assertThat(stored.getStatusChangedBy().toString()).isEqualTo(expected.path("statusChangedBy").asText());
            assertThat(stored.getStatusChangedAt()).isEqualTo(Instant.parse(expected.path("statusChangedAt").asText()));
        } finally { pool.shutdownNow(); }
    }

    /** DB가 잘못된 상태·기록 누락·없는 처리자·비환자 정지를 거부하는지 확인한다. */
    @Test void enforcesDatabasePatientStatusConstraints() {
        Account patient = account(Role.PATIENT), admin = account(Role.SYSTEM_ADMIN), hospital = account(Role.HOSPITAL_ADMIN); String id = patient.id().toString();
        assertDatabaseConstraint(() -> jdbc.update("update barobom.user_accounts set status='PENDING' where id=?", id), 3819);
        assertDatabaseConstraint(() -> jdbc.update("update barobom.user_accounts set status='SUSPENDED' where id=?", id), 3819);
        assertDatabaseConstraint(() -> jdbc.update("update barobom.user_accounts set status_changed_at=current_timestamp(6) where id=?", id), 3819);
        assertDatabaseConstraint(() -> jdbc.update("update barobom.user_accounts set status='SUSPENDED',status_changed_by=?,status_changed_at=current_timestamp(6) where id=?", UUID.randomUUID().toString(), id), 1452);
        for (Account target : List.of(admin, hospital)) assertDatabaseConstraint(() -> jdbc.update("update barobom.user_accounts set status='SUSPENDED',status_changed_by=?,status_changed_at=current_timestamp(6) where id=?", admin.id().toString(), target.id().toString()), 3819);
    }

    /** Spring 예외 분류 대신 실제 MySQL의 CHECK·외래 키 오류 코드를 확인한다. */
    private void assertDatabaseConstraint(Runnable action, int errorCode) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(org.springframework.dao.DataAccessException.class, failure -> {
            assertThat(failure.getMostSpecificCause()).isInstanceOf(java.sql.SQLException.class);
            assertThat(((java.sql.SQLException) failure.getMostSpecificCause()).getErrorCode()).isEqualTo(errorCode);
        });
    }

    /** 새 API의 인증·요청 enum·마스킹·예약 수 null 계약과 기존 병원 상태 문서를 함께 확인한다. */
    @Test void documentsPatientApiWithoutCollidingWithHospitalSchemas() throws Exception {
        JsonNode doc = body(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        for (String path : List.of(PATH, PATH + "/{id}/status")) {
            JsonNode operation = doc.path("paths").path(path).path(path.equals(PATH) ? "get" : "patch");
            for (String response : List.of("200", "400", "401", "403", "503")) assertThat(operation.path("responses").has(response)).isTrue();
            assertThat(operation.path("security").get(0).has("bearerAuth")).isTrue();
            for (JsonNode parameter : operation.path("parameters")) assertThat(parameter.path("name").asText()).isNotEqualTo("authentication");
        }
        var schemas = doc.path("components").path("schemas");
        assertThat(schemas.path("ManagedPatient").path("properties").has("email")).isFalse();
        assertThat(schemas.path("ManagedPatient").path("properties").path("reservationCount").path("type").asText()).isEqualTo("integer");
        assertThat(schemas.path("PatientStatusChange").path("properties").path("status").path("enum").toString()).contains("ACTIVE", "SUSPENDED");
        assertThat(schemas.path("StatusChange").path("properties").path("status").path("enum").toString()).contains("ACTIVE", "SUSPENDED");
        assertThat(schemas.path("Account").path("properties").has("accountStatus")).isTrue();
        assertThat(schemas.path("Token").path("properties").has("accountStatus")).isTrue();
    }

    /** 환자 경로·일반 비공개 경로의 실제 인증 검사를 위한 테스트 컨트롤러를 등록한다. */
    @TestConfiguration static class ScopeConfiguration {
        /** 테스트용 경로를 등록한다. */
        @Bean MemberScopeController memberScopeController() { return new MemberScopeController(); }
    }
    /** 운영과 Swagger에는 등록하지 않는 테스트 전용 컨트롤러다. */
    @RestController @Hidden static class MemberScopeController {
        /** 환자 역할 경로와 일반 비공개 경로가 현재 이용 상태를 확인하는지 검증한다. */
        @GetMapping({"/api/v1/patient/member-scope-check", "/api/v1/member-private-check"})
        Map<String, String> scope(AccountAuthenticationToken authentication) { return Map.of("id", authentication.getAccount().id().toString()); }
    }
}
