package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.Role;
import com.barobom.backend.security.*;
import com.fasterxml.jackson.databind.*;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** 실제 DB·로그인·인증 필터로 회원별 접근과 승인 변경 후 기존 토큰의 동작을 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Import(RoleAccessIntegrationTest.RouteConfiguration.class)
@Transactional
class RoleAccessIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired JwtEncoder encoder;
    @Autowired EntityManager entities;
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicLong BUSINESS_NUMBER = new AtomicLong(1000000000L);

    /** 실제 HTTP 로그인에 사용할 가상 계정 식별자와 이메일이다. */
    private record Fixture(UUID id, String email) { }

    /** 공개 가입으로 만들 수 없는 병원·관리자도 테스트 DB에서만 직접 준비한다. */
    private Fixture account(Role role) {
        UUID id = UUID.randomUUID();
        String email = id + "@example.invalid";
        jdbc.update("insert into barobom.user_accounts (id,email,password_hash,name,role) values (?,?,?,?,?)",
                id.toString(), email, passwords.encode(PASSWORD), "가상 회원", role.name());
        return new Fixture(id, email);
    }

    /** 주소만 가진 가상 병원을 저장하고 ID를 반환한다. */
    private UUID hospital() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into barobom.hospitals (id,name,department_code,business_registration_number,address,phone_number)"
                + " values (?,?,?,?,?,?)", id.toString(), "가상 병원", "INTERNAL_MEDICINE",
                Long.toString(BUSINESS_NUMBER.incrementAndGet()), "테스트 주소", "0200000000");
        return id;
    }

    /** 신청 생성 API 대신 테스트용 승인 대기 신청서를 준비한다. */
    private Fixture hospitalAccount(String status) {
        // 1. 병원 역할의 계정과 승인 대기 신청서를 직접 준비한다.
        Fixture fixture = account(Role.HOSPITAL_ADMIN);
        jdbc.update("insert into barobom.hospital_signup_applications"
                + " (id,applicant_account_id,hospital_name,department_code,business_registration_number,address,"
                + "hospital_phone_number,hospital_info_agreement_version,hospital_info_agreed_at) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), fixture.id().toString(), "가상 신청 병원", "INTERNAL_MEDICINE",
                "0000000000", "테스트 주소", "0200000000", "v1", Instant.now());
        // 2. 승인·반려 상태가 필요하면 필수 심사 정보를 함께 준비한다.
        if (status.equals("APPROVED")) approve(fixture);
        if (status.equals("REJECTED")) {
            Fixture reviewer = account(Role.SYSTEM_ADMIN);
            jdbc.update("update barobom.hospital_signup_applications set status='REJECTED',reviewed_by=?,"
                    + "reviewed_at=CURRENT_TIMESTAMP(6),rejection_reason='가상 반려 사유' where applicant_account_id=?",
                    reviewer.id().toString(), fixture.id().toString());
        }
        entities.clear();
        return fixture;
    }

    /** 승인 API 구현 없이 DB에 승인 완료·소속 연결 상태를 준비한다. */
    private UUID approve(Fixture fixture) {
        // 1. 승인 결과에 연결할 가상 병원과 검토자를 준비한다.
        UUID hospitalId = hospital();
        Fixture reviewer = account(Role.SYSTEM_ADMIN);
        // 2. 신청서에 승인 결과를 기록한다.
        jdbc.update("update barobom.hospital_signup_applications set status='APPROVED',reviewed_by=?,"
                + "reviewed_at=CURRENT_TIMESTAMP(6),approved_hospital_id=? where applicant_account_id=?",
                reviewer.id().toString(), hospitalId.toString(), fixture.id().toString());
        // 3. 계정 소속을 연결하고 다음 조회가 DB 변경을 읽도록 캐시를 비운다.
        jdbc.update("update barobom.user_accounts set hospital_id=? where id=?", hospitalId.toString(), fixture.id().toString());
        entities.clear();
        return hospitalId;
    }

    /** 같은 로그인 API를 호출해 응답을 읽는다. 토큰은 출력하지 않는다. */
    private JsonNode login(Fixture fixture) throws Exception {
        byte[] response = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", fixture.email(), "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }

    /** 토큰의 과거 권한·병원 값보다 DB 상태가 우선하는지 확인할 토큰을 만든다. */
    private String signedClaims(Fixture fixture, Role role, UUID hospitalId) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer("barobom-api").audience(List.of("barobom-client"))
                .subject(fixture.id().toString()).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(900))
                .claim("role", role.name());
        if (hospitalId != null) claims.claim("hospital_id", hospitalId.toString());
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).getTokenValue();
    }

    /** 환자·승인 병원·플랫폼 관리자가 같은 API로 로그인하고 내 정보를 받는지 확인한다. */
    @ParameterizedTest
    @EnumSource(Role.class)
    void commonLoginReturnsCurrentRoleAndApproval(Role role) throws Exception {
        Fixture fixture = role == Role.HOSPITAL_ADMIN ? hospitalAccount("APPROVED") : account(role);
        JsonNode response = login(fixture);
        assertThat(response.path("role").asText()).isEqualTo(role.name());
        assertThat(response.path("expiresIn").asInt()).isEqualTo(900);
        assertThat(response.has("password")).isFalse();
        String token = response.path("accessToken").asText();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value(role.name()))
                .andExpect(jsonPath("$.email").value(fixture.email())).andExpect(jsonPath("$.passwordHash").doesNotExist());
        if (role == Role.HOSPITAL_ADMIN) {
            assertThat(response.path("approvalStatus").asText()).isEqualTo("APPROVED");
            assertThat(response.path("hospitalId").isTextual()).isTrue();
        } else {
            assertThat(response.path("approvalStatus").isNull()).isTrue();
            assertThat(response.path("hospitalId").isNull()).isTrue();
        }
    }

    /** 미승인·반려·신청 누락·잘못된 소속은 로그인만 허용하고 병원 관리는 차단한다. */
    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "REJECTED", "NO_APPLICATION", "MISSING_LINK", "MISMATCHED_LINK", "PENDING_WITH_LINK"})
    void blocksHospitalManagementWithoutValidApprovalAndMembership(String state) throws Exception {
        // 1. 정상 승인 정보가 부족하거나 서로 맞지 않는 상태를 준비한다.
        String initialStatus = switch (state) {
            case "MISSING_LINK", "MISMATCHED_LINK" -> "APPROVED";
            case "PENDING_WITH_LINK" -> "PENDING";
            default -> state;
        };
        Fixture fixture = state.equals("NO_APPLICATION") ? account(Role.HOSPITAL_ADMIN) : hospitalAccount(initialStatus);
        if (state.equals("MISSING_LINK")) jdbc.update("update barobom.user_accounts set hospital_id=NULL where id=?", fixture.id().toString());
        if (state.equals("MISMATCHED_LINK") || state.equals("PENDING_WITH_LINK")) {
            jdbc.update("update barobom.user_accounts set hospital_id=? where id=?", hospital().toString(), fixture.id().toString());
        }
        entities.clear();
        // 2. 로그인과 내 정보 조회는 허용하되 접근할 병원 ID는 반환하지 않는다.
        JsonNode response = login(fixture);
        String token = response.path("accessToken").asText();
        assertThat(response.path("hospitalId").isNull()).isTrue();
        String expectedStatus = state.equals("NO_APPLICATION") ? null : initialStatus;
        assertThat(response.path("approvalStatus").isNull() ? null : response.path("approvalStatus").asText()).isEqualTo(expectedStatus);
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hospitalId").isEmpty());
        // 3. 병원·관리자 경로는 각각 승인 안내와 권한 부족 오류로 차단한다.
        mvc.perform(get("/api/v1/hospital/access-check").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("HOSPITAL_APPROVAL_REQUIRED"));
        mvc.perform(get("/api/v1/admin/access-check").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    /** 환자는 환자 경로만 사용할 수 있는지 확인한다. */
    @Test void patientCannotUseAdminOrHospitalRoutes() throws Exception {
        String token = login(account(Role.PATIENT)).path("accessToken").asText();
        mvc.perform(get("/api/v1/patient/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/hospital/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    /** 플랫폼 관리자는 관리자 경로만 사용할 수 있는지 확인한다. */
    @Test void systemAdminCannotUsePatientOrHospitalRoutes() throws Exception {
        String token = login(account(Role.SYSTEM_ADMIN)).path("accessToken").asText();
        mvc.perform(get("/api/v1/admin/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/patient/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/hospital/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    /** 승인 병원은 자신의 병원에만 접근하고 다른 회원 화면에는 접근하지 못한다. */
    @Test void approvedHospitalCanOnlyAccessOwnHospital() throws Exception {
        JsonNode response = login(hospitalAccount("APPROVED"));
        String token = response.path("accessToken").asText();
        mvc.perform(get("/api/v1/hospital/" + response.path("hospitalId").asText() + "/access-check")
                .header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/hospital/" + UUID.randomUUID() + "/access-check")
                .header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/patient/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    /** 서명된 토큰에 다른 권한이 있어도 실제 환자 계정의 권한을 넘지 못한다. */
    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"SYSTEM_ADMIN", "HOSPITAL_ADMIN"})
    void claimedRoleCannotOverrideDatabaseRole(Role claimedRole) throws Exception {
        String token = signedClaims(account(Role.PATIENT), claimedRole, UUID.randomUUID());
        mvc.perform(get("/api/v1/patient/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/hospital/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    /** 토큰의 병원 ID가 달라도 현재 DB 소속으로만 접근하는지 확인한다. */
    @Test void tokenHospitalClaimCannotOverrideCurrentMembership() throws Exception {
        Fixture fixture = hospitalAccount("APPROVED");
        String own = jdbc.queryForObject("select hospital_id from barobom.user_accounts where id=?", String.class, fixture.id().toString());
        UUID other = hospital();
        String token = signedClaims(fixture, Role.HOSPITAL_ADMIN, other);
        mvc.perform(get("/api/v1/hospital/" + own + "/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/hospital/" + other + "/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    /** 계정이 삭제되면 만료 전 토큰도 더 이상 사용할 수 없는지 확인한다. */
    @Test void deletedAccountCannotReuseExistingToken() throws Exception {
        Fixture fixture = account(Role.PATIENT);
        String token = login(fixture).path("accessToken").asText();
        jdbc.update("delete from barobom.user_accounts where id=?", fixture.id().toString());
        entities.clear();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 관리자 권한을 회수하면 기존 토큰으로 관리자 기능을 사용할 수 없는지 확인한다. */
    @Test void roleChangeAppliesToExistingToken() throws Exception {
        Fixture fixture = account(Role.SYSTEM_ADMIN);
        String token = login(fixture).path("accessToken").asText();
        jdbc.update("update barobom.user_accounts set role='PATIENT' where id=?", fixture.id().toString());
        entities.clear();
        mvc.perform(get("/api/v1/admin/access-check").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("PATIENT"));
    }

    /** 승인 대기 때 발급한 토큰도 승인 후 현재 소속으로 접근할 수 있는지 확인한다. */
    @Test void approvalAppliesWithoutReissuingToken() throws Exception {
        // 1. 승인 대기 상태로 로그인해 병원 ID가 없는 토큰을 발급받는다.
        Fixture fixture = hospitalAccount("PENDING");
        String token = login(fixture).path("accessToken").asText();
        // 2. 테스트 DB에서 승인과 소속 연결 상태를 준비한다.
        UUID hospitalId = approve(fixture);
        // 3. 새 토큰 없이도 현재 승인 상태와 소속을 확인한다.
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.hospitalId").value(hospitalId.toString()));
        mvc.perform(get("/api/v1/hospital/" + hospitalId + "/access-check").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    /** 승인 취소가 기존 병원 토큰에도 즉시 반영되는지 확인한다. */
    @Test void rejectionBlocksPreviouslyApprovedToken() throws Exception {
        Fixture fixture = hospitalAccount("APPROVED");
        String token = login(fixture).path("accessToken").asText();
        jdbc.update("update barobom.hospital_signup_applications set status='REJECTED',approved_hospital_id=NULL,"
                + "rejection_reason='가상 승인 취소' where applicant_account_id=?", fixture.id().toString());
        entities.clear();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.approvalStatus").value("REJECTED"))
                .andExpect(jsonPath("$.hospitalId").isEmpty());
        mvc.perform(get("/api/v1/hospital/access-check").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("HOSPITAL_APPROVAL_REQUIRED"));
    }

    /** 비밀번호가 틀리면 병원 승인 상태나 권한 정보도 노출하지 않는다. */
    @Test void wrongPasswordDoesNotExposeApprovalState() throws Exception {
        Fixture fixture = hospitalAccount("PENDING");
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", fixture.email(), "password", "incorrect-password"))))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.role").doesNotExist()).andExpect(jsonPath("$.approvalStatus").doesNotExist());
    }

    /** Swagger에 프론트 페이지 분기용 응답 필드가 표시되는지 확인한다. */
    @Test void swaggerDescribesCommonLoginFields() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.components.schemas.Token.properties.role").exists())
                .andExpect(jsonPath("$.components.schemas.Token.properties.accountStatus").exists())
                .andExpect(jsonPath("$.components.schemas.Token.properties.approvalStatus").exists())
                .andExpect(jsonPath("$.components.schemas.Token.properties.hospitalId").exists())
                .andExpect(jsonPath("$.components.schemas.Token.properties.hospitalStatus").exists())
                // OpenAPI 3.1은 nullable 대신 허용 타입 목록에 null을 표시한다.
                .andExpect(jsonPath("$.components.schemas.Account.properties.phoneNumber.type", containsInAnyOrder("string", "null")))
                .andExpect(jsonPath("$.paths['/api/v1/auth/me'].get.parameters").doesNotExist());
    }

    /** 실제 기능을 추가하지 않고 필터와 병원 소속 검사를 확인할 경로만 구성한다. */
    @TestConfiguration
    static class RouteConfiguration {
        /** 운영 보안 설정을 사용하는 테스트 경로를 등록한다. */
        @Bean AccessRoutes accessRoutes(HospitalAccess access) { return new AccessRoutes(access); }
    }

    /** 운영 서버에는 등록되지 않는 회원별 접근 검증용 컨트롤러다. */
    @RestController
    static class AccessRoutes {
        private final HospitalAccess access;
        /** 실제 병원 소속 검사 기능을 연결한다. */
        AccessRoutes(HospitalAccess access) { this.access = access; }
        /** 병원 ID가 없는 경로도 승인된 회원만 통과하는지 확인한다. */
        @GetMapping({"/api/v1/admin/access-check", "/api/v1/patient/access-check", "/api/v1/hospital/access-check"})
        Map<String, String> allowed() { return Map.of("status", "allowed"); }
        /** 현재 소속 병원에 대한 접근만 통과시키는지 확인한다. */
        @GetMapping("/api/v1/hospital/{hospitalId}/access-check")
        Map<String, String> ownHospital(@PathVariable UUID hospitalId, AccountAuthenticationToken authentication) {
            access.requireOwnHospital(authentication, hospitalId);
            return Map.of("status", "allowed");
        }
    }
}
