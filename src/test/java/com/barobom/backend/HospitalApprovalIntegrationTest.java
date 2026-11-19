package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.admin.hospital.*;
import com.barobom.backend.auth.*;
import com.barobom.backend.hospital.*;
import com.barobom.backend.hospital.registration.*;
import com.barobom.backend.security.*;
import com.fasterxml.jackson.databind.*;
import io.swagger.v3.oas.annotations.Hidden;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;

/** 실제 신청·로그인·관리자 API와 MySQL로 심사·권한·동시 처리·전체 롤백을 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Import(HospitalApprovalIntegrationTest.ScopeConfiguration.class)
class HospitalApprovalIntegrationTest {
    private static final String PATH = "/api/v1/admin/hospital-applications";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicLong BUSINESS = new AtomicLong(3000000000L);
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired PasswordEncoder passwords;
    @Autowired HospitalApprovalService approvals;
    // 롤백 실험에서만 저장 호출을 실패시키며 그 외에는 실제 Repository를 사용한다.
    @MockitoSpyBean HospitalSignupApplicationRepository applications;
    @MockitoSpyBean HospitalOperatingHoursRepository operatingHours;

    /** 테스트용 로그인 계정 식별자와 이메일이다. */
    private record Account(UUID id, String email) { }
    /** 실제 신청 API가 접수한 신청과 담당자를 묶는다. */
    private record Application(UUID id, UUID accountId, String email, String business) { }

    /** 테스트에서만 관리자·환자 계정을 준비하며 공개 관리자 가입 API는 만들지 않는다. */
    private Account account(Role role) {
        var value = accounts.saveAndFlush(UserAccount.patient(UUID.randomUUID() + "@example.invalid",
                passwords.encode(PASSWORD), "가상 검토자", "01000000000", "v1", "v1", Instant.now()));
        if (role != Role.PATIENT) jdbc.update("update barobom.user_accounts set role=? where id=?", role.name(), value.getId().toString());
        return new Account(value.getId(), value.getEmail());
    }

    /** 공통 로그인 API에서 받은 토큰을 메모리에서만 사용한다. */
    private String login(String email) throws Exception {
        byte[] body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body).path("accessToken").asText();
    }

    /** 새 사업자 번호의 신청서를 실제 병원 가입 API로 접수한다. */
    private Application application() throws Exception { return application(Long.toString(BUSINESS.incrementAndGet())); }

    /** 같은 사업자의 경쟁 신청도 준비할 수 있도록 번호를 지정해 접수한다. */
    private Application application(String business) throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        List<Map<String, Object>> hours = new ArrayList<>();
        for (int day = 1; day <= 7; day++) hours.add(day == 7 ? Map.of("dayOfWeek", day, "closed", true)
                : Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:30", "breakStart", "13:00", "breakEnd", "14:00"));
        Map<String, Object> input = Map.of("account", Map.of("email", email, "password", PASSWORD, "name", "가상 담당자",
                "phoneNumber", "01000000000", "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1")),
                "hospital", Map.of("name", "가상 신청 병원", "departmentCode", "INTERNAL_MEDICINE", "latitude", 37.4765, "longitude", 126.9816, "businessRegistrationNumber", business,
                        "address", "가상 기본 주소", "addressDetail", "가상 3층", "phoneNumber", "02-000-0000"),
                "hospitalInfoAgreement", Map.of("agreed", true, "version", "v1"), "operatingHours", hours);
        byte[] result = mvc.perform(post("/api/v1/hospital-applications").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(input))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
        var body = json.readTree(result);
        return new Application(UUID.fromString(body.path("id").asText()), UUID.fromString(body.path("applicant").path("id").asText()), email, business);
    }

    /** 관리자 승인 API를 호출한다. */
    private org.springframework.test.web.servlet.ResultActions approve(Application application, String token) throws Exception {
        return mvc.perform(post(PATH + "/" + application.id() + "/approve").header("Authorization", "Bearer " + token));
    }

    /** 관리자 반려 API를 호출한다. */
    private org.springframework.test.web.servlet.ResultActions reject(Application application, String token, String reason) throws Exception {
        return mvc.perform(post(PATH + "/" + application.id() + "/reject").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("rejectionReason", reason))));
    }

    /** 본문 없이 관리자 반려 취소 API를 호출한다. */
    private org.springframework.test.web.servlet.ResultActions cancelRejection(Application application, String token) throws Exception {
        return mvc.perform(post(PATH + "/" + application.id() + "/cancel-rejection").header("Authorization", "Bearer " + token));
    }

    /** 신청 행 전체를 읽어 취소·실패 전후의 보존 여부를 비교한다. */
    private Map<String, Object> applicationRow(Application application) {
        return jdbc.queryForMap("select * from barobom.hospital_signup_applications where id=?", application.id().toString());
    }

    /** 거절·롤백 뒤 실제 병원과 소속·심사 결과가 생기지 않았는지 확인한다. */
    private void assertPendingWithoutHospital(Application application) {
        var value = applications.findById(application.id()).orElseThrow();
        assertThat(value.getStatus()).isEqualTo(HospitalApplicationStatus.PENDING);
        assertThat(value.getReviewedBy()).isNull(); assertThat(value.getReviewedAt()).isNull();
        assertThat(value.getApprovedHospitalId()).isNull(); assertThat(value.getRejectionReason()).isNull();
        assertThat(accounts.findById(application.accountId()).orElseThrow().getHospitalId()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, application.business())).isZero();
    }

    /** enum 도입 전 저장된 다른 진료과 코드도 본인·관리자 조회와 승인에서 유지한다. */
    @Test void preservesHistoricalDepartmentCodeDuringReadAndApproval() throws Exception {
        // 1. 정상 신청을 만든 뒤 과거에 허용됐던 코드가 저장된 상황을 임시 DB에 준비한다.
        Application application = application();
        jdbc.update("update barobom.hospital_signup_applications set department_code='LEGACY_SPECIALTY' where id=?", application.id().toString());
        String adminToken = login(account(Role.SYSTEM_ADMIN).email());
        String applicantToken = login(application.email());
        // 2. 두 조회 API는 저장된 원래 코드를 그대로 반환한다.
        mvc.perform(get(PATH + "/" + application.id()).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hospital.departmentCode").value("LEGACY_SPECIALTY"));
        mvc.perform(get("/api/v1/hospital-applications/me").header("Authorization", "Bearer " + applicantToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hospital.departmentCode").value("LEGACY_SPECIALTY"));
        // 3. 이미 접수된 신청의 승인은 그대로 가능하고 실제 병원에도 원래 문자열을 복사한다.
        approve(application, adminToken).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select h.department_code from barobom.hospitals h join barobom.hospital_signup_applications a"
                + " on a.approved_hospital_id=h.id where a.id=?", String.class, application.id().toString())).isEqualTo("LEGACY_SPECIALTY");
    }

    /** 신청 목록의 본인 항목과 마스킹된 상세·서버 검토자·승인 후 기존 토큰 접근을 확인한다. */
    @Test void approvesApplicationAndConnectsHospitalWithExistingApplicantToken() throws Exception {
        // 1. 실제 신청·로그인으로 승인 대기 담당자와 관리자 토큰을 준비한다.
        Application application = application(); Account admin = account(Role.SYSTEM_ADMIN);
        String adminToken = login(admin.email()), applicantToken = login(application.email());
        mvc.perform(get(PATH + "/" + application.id()).header("Authorization", "Bearer " + adminToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.applicant.maskedPhoneNumber").value("010-****-0000"))
                .andExpect(jsonPath("$.applicant.phoneNumber").doesNotExist()).andExpect(jsonPath("$.applicant.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.hospital.address").value("가상 기본 주소")).andExpect(jsonPath("$.operatingHours.length()").value(7));
        // 2. 클라이언트가 지정한 검토자·시각·상태 대신 서버의 승인 결과를 사용한다.
        Instant before = Instant.now().minusSeconds(1);
        byte[] response = mvc.perform(post(PATH + "/" + application.id() + "/approve").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("reviewedBy", UUID.randomUUID().toString(),
                        "reviewedAt", "2000-01-01T00:00:00Z", "status", "REJECTED"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.reviewedBy").value(admin.id().toString())).andExpect(jsonPath("$.rejectionReason").isEmpty())
                .andReturn().getResponse().getContentAsByteArray();
        String hospitalId = json.readTree(response).path("approvedHospitalId").asText();
        // 3. 실제 병원·일정 7행·담당자 소속·심사 결과가 같은 DB에 저장됐는지 확인한다.
        var reviewed = applications.findById(application.id()).orElseThrow();
        assertThat(reviewed.getReviewedAt()).isBetween(before, Instant.now().plusSeconds(1));
        assertThat(reviewed.getReviewedAt()).isEqualTo(Instant.parse(json.readTree(response).path("reviewedAt").asText()));
        assertThat(accounts.findById(application.accountId()).orElseThrow().getHospitalId()).isEqualTo(UUID.fromString(hospitalId));
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_operating_hours where hospital_id=?", Long.class, hospitalId)).isEqualTo(7);
        assertThat(jdbc.queryForObject("select address from barobom.hospitals where id=?", String.class, hospitalId)).isEqualTo("가상 기본 주소");
        // 신청서의 좌표를 실제 병원으로 복사한다.
        assertThat(jdbc.queryForMap("select latitude,longitude from barobom.hospitals where id=?", hospitalId))
                .containsEntry("latitude", new java.math.BigDecimal("37.4765000")).containsEntry("longitude", new java.math.BigDecimal("126.9816000"));
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_application_hours s join barobom.hospital_operating_hours h on h.day_of_week=s.day_of_week"
                + " where s.application_id=? and h.hospital_id=? and h.closed=s.closed and h.open_time<=>s.open_time and h.close_time<=>s.close_time"
                + " and h.break_start<=>s.break_start and h.break_end<=>s.break_end", Long.class, application.id().toString(), hospitalId)).isEqualTo(7);
        // 4. 새 로그인 없이 현재 승인 상태를 읽고 실제 소속 검사 기능을 통과한다.
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + applicantToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED")).andExpect(jsonPath("$.hospitalId").value(hospitalId));
        mvc.perform(get("/api/v1/hospital-applications/me").header("Authorization", "Bearer " + applicantToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.hospitalId").value(hospitalId));
        mvc.perform(get("/api/v1/hospital/" + hospitalId + "/approval-scope-check").header("Authorization", "Bearer " + applicantToken)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/hospital/" + UUID.randomUUID() + "/approval-scope-check").header("Authorization", "Bearer " + applicantToken))
                .andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/summary").header("Authorization", "Bearer " + applicantToken)).andExpect(status().isForbidden());
        // 실제 운영 정보의 변경이 신청 당시 스냅샷을 바꾸지 않는지도 확인한다.
        jdbc.update("update barobom.hospitals set name='가상 운영 병원' where id=?", hospitalId);
        jdbc.update("update barobom.hospital_operating_hours set open_time='10:00' where hospital_id=? and day_of_week=1", hospitalId);
        mvc.perform(get(PATH + "/" + application.id()).header("Authorization", "Bearer " + adminToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.hospital.name").value("가상 신청 병원")).andExpect(jsonPath("$.operatingHours[0].openTime").value("09:00"));
    }

    /** 반려 후 병원을 만들지 않고 기존 담당자 토큰으로 사유를 확인할 수 있는지 검증한다. */
    @Test void rejectsApplicationWithServerReviewerAndReason() throws Exception {
        Application application = application(); Account admin = account(Role.SYSTEM_ADMIN);
        String token = login(admin.email()), applicantToken = login(application.email());
        reject(application, token, " 가상 정보 보완 요청 ").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED")).andExpect(jsonPath("$.rejectionReason").value("가상 정보 보완 요청"))
                .andExpect(jsonPath("$.reviewedBy").value(admin.id().toString())).andExpect(jsonPath("$.approvedHospitalId").isEmpty());
        assertThat(accounts.findById(application.accountId()).orElseThrow().getHospitalId()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, application.business())).isZero();
        mvc.perform(get("/api/v1/hospital-applications/me").header("Authorization", "Bearer " + applicantToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED")).andExpect(jsonPath("$.rejectionReason").value("가상 정보 보완 요청"));
        mvc.perform(get("/api/v1/hospital/" + UUID.randomUUID() + "/approval-scope-check").header("Authorization", "Bearer " + applicantToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("HOSPITAL_APPROVAL_REQUIRED"));
    }

    /** 반려 취소는 심사 결과만 비우고 신청 정보·일정·기존 토큰·상태별 건수를 유지한다. */
    @Test void cancelsRejectionAndPreservesOriginalApplication() throws Exception {
        // 1. 실제 가입·반려 API로 대상과 로그인 토큰을 준비한다.
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        String applicantToken = login(application.email());
        reject(application, token, "가상 반려 사유").andExpect(status().isOk());
        Map<String, Object> original = applicationRow(application);
        var hours = jdbc.queryForList("select * from barobom.hospital_application_hours where application_id=? order by day_of_week", application.id().toString());
        long pendingBefore = applications.countByStatus(HospitalApplicationStatus.PENDING);
        long rejectedBefore = applications.countByStatus(HospitalApplicationStatus.REJECTED);
        long approvedBefore = applications.countByStatus(HospitalApplicationStatus.APPROVED);
        // 2. 본문 없이 취소하고 전용 응답에 신청 ID와 대기 상태만 있는지 확인한다.
        byte[] response = cancelRejection(application, token).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(application.id().toString())).andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(json.readTree(response).size()).isEqualTo(2);
        assertPendingWithoutHospital(application);
        Map<String, Object> after = applicationRow(application);
        for (String field : List.of("status", "rejection_reason", "reviewed_by", "reviewed_at", "updated_at")) {
            original.remove(field); after.remove(field);
        }
        assertThat(after).isEqualTo(original);
        assertThat(jdbc.queryForList("select * from barobom.hospital_application_hours where application_id=? order by day_of_week", application.id().toString())).isEqualTo(hours);
        assertThat(accounts.findById(application.accountId()).orElseThrow().getRole()).isEqualTo(Role.HOSPITAL_ADMIN);
        // 3. 관리자·본인 조회와 기존 토큰에서 대기 상태와 비워진 심사 결과를 바로 확인한다.
        for (String path : List.of(PATH + "/" + application.id(), "/api/v1/hospital-applications/me")) {
            mvc.perform(get(path).header("Authorization", "Bearer " + (path.equals("/api/v1/hospital-applications/me") ? applicantToken : token)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"))
                    .andExpect(jsonPath("$.reviewedAt").isEmpty()).andExpect(jsonPath("$.rejectionReason").isEmpty());
        }
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + applicantToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("PENDING")).andExpect(jsonPath("$.hospitalId").isEmpty());
        mvc.perform(get("/api/v1/hospital/" + UUID.randomUUID() + "/approval-scope-check").header("Authorization", "Bearer " + applicantToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("HOSPITAL_APPROVAL_REQUIRED"));
        // 4. 취소한 한 건만 대기로 이동하고 승인 완료 건수는 그대로인지 확인한다.
        mvc.perform(get(PATH + "/summary").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(pendingBefore + 1)).andExpect(jsonPath("$.rejectedCount").value(rejectedBefore - 1))
                .andExpect(jsonPath("$.approvedCount").value(approvedBefore));
    }

    /** 취소한 같은 신청을 다시 승인하거나 반려할 수 있는지 실제 API로 확인한다. */
    @ParameterizedTest @ValueSource(strings = {"approve", "reject"})
    void reviewsApplicationAgainAfterRejectionCancellation(String action) throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        reject(application, token, "이전 반려 사유").andExpect(status().isOk());
        cancelRejection(application, token).andExpect(status().isOk());
        if (action.equals("approve")) {
            approve(application, token).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"))
                    .andExpect(jsonPath("$.approvedHospitalId").isNotEmpty()).andExpect(jsonPath("$.rejectionReason").isEmpty());
            var reviewed = applications.findById(application.id()).orElseThrow();
            assertThat(accounts.findById(application.accountId()).orElseThrow().getHospitalId()).isEqualTo(reviewed.getApprovedHospitalId());
            assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_operating_hours where hospital_id=?", Long.class, reviewed.getApprovedHospitalId().toString())).isEqualTo(7);
        } else {
            reject(application, token, "다시 확인한 반려 사유").andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REJECTED")).andExpect(jsonPath("$.rejectionReason").value("다시 확인한 반려 사유"));
            assertThat(accounts.findById(application.accountId()).orElseThrow().getHospitalId()).isNull();
        }
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, application.business()))
                .isEqualTo(action.equals("approve") ? 1L : 0L);
    }

    /** 대기·승인 완료 신청은 반려 취소하지 않고 기존 심사 결과를 보존한다. */
    @ParameterizedTest @ValueSource(strings = {"PENDING", "APPROVED"})
    void doesNotCancelRejectionForOtherStatuses(String initialStatus) throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        if (initialStatus.equals("APPROVED")) approve(application, token).andExpect(status().isOk());
        Map<String, Object> before = applicationRow(application);
        cancelRejection(application, token).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_NOT_REJECTED"));
        assertThat(applicationRow(application)).isEqualTo(before);
    }

    /** 반려 취소가 실제 DB에 반영된 직후 실패해도 이전 반려 결과 전체가 복구되는지 확인한다. */
    @Test void rollsBackCancellationAfterDatabaseFlush() throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        reject(application, token, "유지할 반려 사유").andExpect(status().isOk());
        Map<String, Object> before = applicationRow(application); AtomicBoolean flushed = new AtomicBoolean();
        try {
            // 1. 변경된 상태를 실제 MySQL에 쓴 다음 제어된 저장 예외를 발생시킨다.
            doAnswer(invocation -> {
                applications.flush();
                assertThat(jdbc.queryForObject("select status from barobom.hospital_signup_applications where id=?", String.class, application.id().toString())).isEqualTo("PENDING");
                flushed.set(true);
                throw new DataIntegrityViolationException("controlled cancellation storage failure");
            }).when(applications).saveAndFlush(any(HospitalSignupApplication.class));
            cancelRejection(application, token).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
            // 2. 트랜잭션 종료 뒤 사유·처리자·처리일을 포함한 원래 행과 같은지 확인한다.
            assertThat(flushed.get()).isTrue();
            assertThat(applicationRow(application)).isEqualTo(before);
        } finally { reset(applications); }
    }

    /** 동시에 같은 반려를 취소하면 한 요청만 성공하고 다른 요청은 최신 상태 충돌을 받는다. */
    @Test void serializesConcurrentRejectionCancellations() throws Exception {
        Application application = application();
        List<String> tokens = List.of(login(account(Role.SYSTEM_ADMIN).email()), login(account(Role.SYSTEM_ADMIN).email()));
        reject(application, tokens.get(0), "가상 반려 사유").andExpect(status().isOk());
        var results = competing(application, application, tokens, List.of("cancel-rejection", "cancel-rejection"));
        assertThat(results.stream().map(value -> value.path("httpStatus").asInt()).toList()).containsExactlyInAnyOrder(200, 409);
        assertThat(results.stream().filter(value -> value.path("httpStatus").asInt() == 409).findFirst().orElseThrow().path("code").asText())
                .isEqualTo("APPLICATION_NOT_REJECTED");
        assertPendingWithoutHospital(application);
    }

    /** 취소와 재심사가 겹쳐도 잠금 순서에 맞는 최종 결과와 병원 연결만 저장한다. */
    @ParameterizedTest @ValueSource(strings = {"approve", "reject"})
    void serializesCancellationAndReview(String action) throws Exception {
        Application application = application();
        List<String> tokens = List.of(login(account(Role.SYSTEM_ADMIN).email()), login(account(Role.SYSTEM_ADMIN).email()));
        reject(application, tokens.get(0), "처음 반려 사유").andExpect(status().isOk());
        var results = competing(application, application, tokens, List.of("cancel-rejection", action));
        assertThat(results.get(0).path("httpStatus").asInt()).isEqualTo(200);
        int reviewStatus = results.get(1).path("httpStatus").asInt();
        assertThat(reviewStatus).isIn(200, 409);
        var value = applications.findById(application.id()).orElseThrow();
        if (reviewStatus == 409) {
            assertThat(results.get(1).path("code").asText()).isEqualTo("APPLICATION_ALREADY_REVIEWED");
            assertPendingWithoutHospital(application);
        } else {
            assertThat(value.getStatus()).isEqualTo(action.equals("approve") ? HospitalApplicationStatus.APPROVED : HospitalApplicationStatus.REJECTED);
            assertThat(value.getReviewedBy()).isNotNull(); assertThat(value.getReviewedAt()).isNotNull();
            if (action.equals("reject")) assertThat(value.getRejectionReason()).isEqualTo("가상 동시 반려");
        }
        boolean approved = value.getStatus() == HospitalApplicationStatus.APPROVED;
        assertThat(accounts.findById(application.accountId()).orElseThrow().getHospitalId()).isEqualTo(value.getApprovedHospitalId());
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, application.business())).isEqualTo(approved ? 1L : 0L);
    }

    /** 로그인 당시 관리자였어도 현재 역할이 취소됐다면 직접 서비스 호출도 거절한다. */
    @Test void rejectsCancellationByRevokedReviewer() throws Exception {
        Application application = application(); Account admin = account(Role.SYSTEM_ADMIN); String token = login(admin.email());
        reject(application, token, "유지할 반려 사유").andExpect(status().isOk());
        Map<String, Object> before = applicationRow(application);
        AuthDtos.Account earlier = AuthDtos.Account.from(accounts.findById(admin.id()).orElseThrow(), null, null, null);
        jdbc.update("update barobom.user_accounts set role='PATIENT' where id=?", admin.id().toString());
        cancelRejection(application, token).andExpect(status().isForbidden());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> approvals.cancelRejection(earlier, application.id()))
                .isInstanceOfSatisfying(com.barobom.backend.common.ApiException.class, failure -> assertThat(failure.code()).isEqualTo("ACCESS_DENIED"));
        assertThat(applicationRow(application)).isEqualTo(before);
    }

    /** 상태별 건수와 필터·페이지 크기·최신순·목록 연락처 제외를 확인한다. */
    @Test void listsStatusPagesAndCountsAllStatuses() throws Exception {
        String token = login(account(Role.SYSTEM_ADMIN).email());
        long pendingBefore = applications.countByStatus(HospitalApplicationStatus.PENDING);
        long approvedBefore = applications.countByStatus(HospitalApplicationStatus.APPROVED);
        long rejectedBefore = applications.countByStatus(HospitalApplicationStatus.REJECTED);
        Application first = application(), second = application(), third = application();
        approve(second, token).andExpect(status().isOk()); reject(third, token, "가상 반려").andExpect(status().isOk());
        mvc.perform(get(PATH + "/summary").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(pendingBefore + 1)).andExpect(jsonPath("$.approvedCount").value(approvedBefore + 1))
                .andExpect(jsonPath("$.rejectedCount").value(rejectedBefore + 1));
        // 동일 접수 시각의 정렬도 확인하도록 두 신청을 같은 미래 시각으로 준비한다.
        Application fourth = application();
        jdbc.update("update barobom.hospital_signup_applications set created_at='2030-01-01 00:00:00' where id in (?,?)", first.id().toString(), fourth.id().toString());
        List<String> expected = jdbc.queryForList("select id from barobom.hospital_signup_applications where status='PENDING' order by created_at desc,id desc", String.class);
        for (int page = 0; page < 2; page++) {
            mvc.perform(get(PATH).param("page", Integer.toString(page)).param("size", "1").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(expected.get(page)))
                    .andExpect(jsonPath("$.totalElements").value(expected.size())).andExpect(jsonPath("$.hasNext").value(page + 1 < expected.size()))
                    .andExpect(jsonPath("$.items[0].email").doesNotExist()).andExpect(jsonPath("$.items[0].phoneNumber").doesNotExist());
        }
        for (String status : List.of("APPROVED", "REJECTED")) {
            byte[] body = mvc.perform(get(PATH).param("status", status).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            for (JsonNode item : json.readTree(body).path("items")) assertThat(item.path("status").asText()).isEqualTo(status);
        }
        mvc.perform(get(PATH).param("page", "1000000").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.hasNext").value(false));
    }

    /** 모든 관리자 API에서 미로그인·환자·승인 대기 병원의 접근을 차단한다. */
    @ParameterizedTest @ValueSource(strings = {"summary", "list", "detail", "approve", "reject", "cancel-rejection"})
    void restrictsAllAdminOperations(String operation) throws Exception {
        Application application = application();
        List<String> tokens = Arrays.asList(null, login(account(Role.PATIENT).email()), login(application.email()));
        String path = PATH + switch (operation) {
            case "summary" -> "/summary"; case "list" -> ""; case "detail" -> "/" + application.id();
            default -> "/" + application.id() + "/" + operation;
        };
        for (String token : tokens) {
            var builder = Set.of("approve", "reject", "cancel-rejection").contains(operation) ? post(path) : get(path);
            if (token != null) builder.header("Authorization", "Bearer " + token);
            if (operation.equals("reject")) builder.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("rejectionReason", "가상 반려")));
            mvc.perform(builder).andExpect(token == null ? status().isUnauthorized() : status().isForbidden());
        }
        assertPendingWithoutHospital(application);
    }

    /** 잘못된 페이지·상태·숫자 입력은 500이 아닌 공통 입력 오류로 안내한다. */
    @ParameterizedTest @CsvSource({"page,-1", "size,0", "size,51", "page,abc", "status,UNKNOWN"})
    void rejectsInvalidListQuery(String key, String value) throws Exception {
        mvc.perform(get(PATH).param(key, value).header("Authorization", "Bearer " + login(account(Role.SYSTEM_ADMIN).email())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    /** 없는 신청과 잘못된 UUID를 조회·심사할 때 상태 코드를 구분한다. */
    @ParameterizedTest @ValueSource(strings = {"detail", "approve", "reject", "cancel-rejection"})
    void distinguishesMissingAndMalformedApplicationId(String operation) throws Exception {
        String token = login(account(Role.SYSTEM_ADMIN).email());
        for (String id : List.of(UUID.randomUUID().toString(), "invalid-id")) {
            String path = PATH + "/" + id + (operation.equals("detail") ? "" : "/" + operation);
            var builder = operation.equals("detail") ? get(path) : post(path);
            if (operation.equals("reject")) builder.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("rejectionReason", "가상 반려")));
            mvc.perform(builder.header("Authorization", "Bearer " + token))
                    .andExpect(id.equals("invalid-id") ? status().isBadRequest() : status().isNotFound())
                    .andExpect(jsonPath("$.code").value(id.equals("invalid-id") ? "INVALID_REQUEST" : "APPLICATION_NOT_FOUND"));
        }
    }

    /** 누락·null·공백·500자 초과 반려 사유로는 신청 상태를 바꾸지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"missing", "null", "blank", "long"})
    void rejectsInvalidRejectionReason(String scenario) throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        Map<String, Object> body = new HashMap<>();
        if (scenario.equals("null")) body.put("rejectionReason", null);
        if (scenario.equals("blank")) body.put("rejectionReason", "   ");
        if (scenario.equals("long")) body.put("rejectionReason", "가".repeat(501));
        mvc.perform(post(PATH + "/" + application.id() + "/reject").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertPendingWithoutHospital(application);
    }

    /** 최대 길이의 사유를 허용하고 클라이언트의 검토자·시각 입력은 무시한다. */
    @Test void acceptsMaximumReasonAndIgnoresClientReviewMetadata() throws Exception {
        Application application = application(); Account admin = account(Role.SYSTEM_ADMIN);
        String reason = "가".repeat(500);
        mvc.perform(post(PATH + "/" + application.id() + "/reject").header("Authorization", "Bearer " + login(admin.email()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("rejectionReason", reason,
                        "reviewedBy", UUID.randomUUID().toString(), "reviewedAt", "2000-01-01T00:00:00Z", "approvedHospitalId", UUID.randomUUID().toString()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reviewedBy").value(admin.id().toString()))
                .andExpect(jsonPath("$.rejectionReason").value(reason)).andExpect(jsonPath("$.approvedHospitalId").isEmpty());
        assertThat(applications.findById(application.id()).orElseThrow().getReviewedAt()).isAfter(Instant.parse("2020-01-01T00:00:00Z"));
    }

    /** 이미 승인·반려된 신청은 두 동작 모두 다시 처리하지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"approve", "reject"})
    void doesNotOverwriteCompletedReview(String firstAction) throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        if (firstAction.equals("approve")) approve(application, token).andExpect(status().isOk());
        else reject(application, token, "처음 사유").andExpect(status().isOk());
        var before = applications.findById(application.id()).orElseThrow();
        approve(application, token).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_ALREADY_REVIEWED"));
        reject(application, token, "다른 사유").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_ALREADY_REVIEWED"));
        var after = applications.findById(application.id()).orElseThrow();
        assertThat(after.getReviewedBy()).isEqualTo(before.getReviewedBy()); assertThat(after.getReviewedAt()).isEqualTo(before.getReviewedAt());
        assertThat(after.getRejectionReason()).isEqualTo(before.getRejectionReason());
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, application.business()))
                .isEqualTo(firstAction.equals("approve") ? 1L : 0L);
    }

    /** 신청자의 역할·소속이 달라졌다면 승인 권한을 부여하지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"role", "membership"})
    void rejectsApplicantStateConflict(String scenario) throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        if (scenario.equals("role")) jdbc.update("update barobom.user_accounts set role='PATIENT' where id=?", application.accountId().toString());
        else {
            UUID hospitalId = UUID.randomUUID();
            jdbc.update("insert into barobom.hospitals(id,name,department_code,business_registration_number,address,phone_number) values(?,?,?,?,?,?)",
                    hospitalId.toString(), "가상 이전 소속", "INTERNAL_MEDICINE", Long.toString(BUSINESS.incrementAndGet()), "가상 주소", "020000000");
            jdbc.update("update barobom.user_accounts set hospital_id=? where id=?", hospitalId.toString(), application.accountId().toString());
        }
        approve(application, token).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICANT_STATE_CONFLICT"));
        assertThat(applications.findById(application.id()).orElseThrow().getStatus()).isEqualTo(HospitalApplicationStatus.PENDING);
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, application.business())).isZero();
    }

    /** 월~일 일정이 빠진 신청은 실제 병원을 만들기 전에 거절한다. */
    @Test void rejectsIncompleteWeeklySchedule() throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        jdbc.update("delete from barobom.hospital_application_hours where application_id=? and day_of_week=1", application.id().toString());
        approve(application, token).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPLICATION_SCHEDULE_INCOMPLETE"));
        assertPendingWithoutHospital(application);
    }

    /** 다른 신청에서 이미 승인한 사업자 번호로 실제 병원을 중복 생성하지 않는다. */
    @Test void rejectsBusinessAlreadyApprovedThroughAnotherApplication() throws Exception {
        Application first = application(), second = application(first.business()); String token = login(account(Role.SYSTEM_ADMIN).email());
        approve(first, token).andExpect(status().isOk());
        approve(second, token).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOSPITAL_ALREADY_REGISTERED"));
        assertThat(applications.findById(second.id()).orElseThrow().getStatus()).isEqualTo(HospitalApplicationStatus.PENDING);
        assertThat(accounts.findById(second.accountId()).orElseThrow().getHospitalId()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, first.business())).isEqualTo(1);
    }

    /** 중간 일정 저장 또는 마지막 심사 저장이 실패하면 앞선 병원·일정·소속도 롤백된다. */
    @ParameterizedTest @ValueSource(strings = {"hours", "review"})
    void rollsBackAllApprovalChangesOnStorageFailure(String stage) throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        long hoursBefore = jdbc.queryForObject("select count(*) from barobom.hospital_operating_hours", Long.class);
        try {
            if (stage.equals("hours")) doThrow(new DataIntegrityViolationException("controlled operating schedule failure")).when(operatingHours)
                    .saveAllAndFlush(org.mockito.ArgumentMatchers.<Iterable<HospitalOperatingHours>>any());
            else doThrow(new DataIntegrityViolationException("controlled review storage failure")).when(applications).saveAndFlush(any(HospitalSignupApplication.class));
            approve(application, token).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
            assertPendingWithoutHospital(application);
            assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_operating_hours", Long.class)).isEqualTo(hoursBefore);
        } finally { reset(applications, operatingHours); }
    }

    /** 같은 신청에 동시에 승인·반려 또는 같은 동작을 해도 한 요청만 성공하는지 확인한다. */
    @ParameterizedTest @ValueSource(strings = {"approve-approve", "reject-reject", "approve-reject"})
    void serializesCompetingReviews(String actions) throws Exception {
        Application application = application();
        List<String> tokens = List.of(login(account(Role.SYSTEM_ADMIN).email()), login(account(Role.SYSTEM_ADMIN).email()));
        List<String> action = List.of(actions.split("-"));
        var results = competing(application, application, tokens, action);
        assertThat(results.stream().map(value -> value.path("httpStatus").asInt()).toList()).containsExactlyInAnyOrder(200, 409);
        var reviewed = applications.findById(application.id()).orElseThrow();
        boolean approved = reviewed.getStatus() == HospitalApplicationStatus.APPROVED;
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, application.business()))
                .isEqualTo(approved ? 1L : 0L);
        assertThat(accounts.findById(application.accountId()).orElseThrow().getHospitalId()).isEqualTo(reviewed.getApprovedHospitalId());
        if (approved) assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_operating_hours where hospital_id=?", Long.class, reviewed.getApprovedHospitalId().toString())).isEqualTo(7);
    }

    /** 다른 신청의 같은 사업자를 동시에 승인해도 실제 병원은 한 곳만 생긴다. */
    @Test void preventsConcurrentApprovalOfSameBusiness() throws Exception {
        Application first = application(), second = application(first.business());
        var results = competing(first, second, List.of(login(account(Role.SYSTEM_ADMIN).email()), login(account(Role.SYSTEM_ADMIN).email())), List.of("approve", "approve"));
        assertThat(results.stream().map(value -> value.path("httpStatus").asInt()).toList()).containsExactlyInAnyOrder(200, 409);
        assertThat(results.stream().filter(value -> value.path("httpStatus").asInt() == 409).findFirst().orElseThrow().path("code").asText())
                .isEqualTo("HOSPITAL_ALREADY_REGISTERED");
        assertThat(List.of(applications.findById(first.id()).orElseThrow().getStatus(), applications.findById(second.id()).orElseThrow().getStatus()))
                .containsExactlyInAnyOrder(HospitalApplicationStatus.APPROVED, HospitalApplicationStatus.PENDING);
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospitals where business_registration_number=?", Long.class, first.business())).isEqualTo(1);
    }

    /** 두 HTTP 심사 요청을 같은 시작점에서 실행하고 응답 값만 메모리에 모은다. */
    private List<JsonNode> competing(Application first, Application second, List<String> tokens, List<String> actions) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2); CountDownLatch start = new CountDownLatch(1);
        try {
            List<Application> applications = List.of(first, second);
            List<Future<JsonNode>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    var result = switch (actions.get(index)) {
                        case "approve" -> approve(applications.get(index), tokens.get(index));
                        case "cancel-rejection" -> cancelRejection(applications.get(index), tokens.get(index));
                        default -> reject(applications.get(index), tokens.get(index), "가상 동시 반려");
                    };
                    var response = result.andReturn().getResponse();
                    var body = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(response.getContentAsByteArray());
                    body.put("httpStatus", response.getStatus()); return body;
                }));
            }
            start.countDown();
            return List.of(futures.get(0).get(25, TimeUnit.SECONDS), futures.get(1).get(25, TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }

    /** 로그인 후 관리자 역할이 취소되거나 서비스에 예전 프로필이 전달돼도 심사하지 않는다. */
    @Test void rejectsRevokedReviewerRole() throws Exception {
        Application application = application(); Account admin = account(Role.SYSTEM_ADMIN); String token = login(admin.email());
        AuthDtos.Account earlier = AuthDtos.Account.from(accounts.findById(admin.id()).orElseThrow(), null, null, null);
        jdbc.update("update barobom.user_accounts set role='PATIENT' where id=?", admin.id().toString());
        approve(application, token).andExpect(status().isForbidden());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> approvals.approve(earlier, application.id()))
                .isInstanceOfSatisfying(com.barobom.backend.common.ApiException.class, failure -> assertThat(failure.code()).isEqualTo("ACCESS_DENIED"));
        assertPendingWithoutHospital(application);
    }

    /** 기존 연락처가 없거나 지원 형식 밖이면 원본을 그대로 노출하지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"missing", "unsupported", "hyphen"})
    void masksLegacyContactWithoutUpdatingIt(String scenario) throws Exception {
        Application application = application(); String token = login(account(Role.SYSTEM_ADMIN).email());
        String phone = scenario.equals("missing") ? null : scenario.equals("unsupported") ? "legacy-contact" : "010-0000-0000";
        jdbc.update("update barobom.user_accounts set phone_number=? where id=?", phone, application.accountId().toString());
        var response = mvc.perform(get(PATH + "/" + application.id()).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        if (scenario.equals("hyphen")) response.andExpect(jsonPath("$.applicant.maskedPhoneNumber").value("010-****-0000"));
        else response.andExpect(jsonPath("$.applicant.maskedPhoneNumber").isEmpty());
        assertThat(accounts.findById(application.accountId()).orElseThrow().getPhoneNumber()).isEqualTo(phone);
    }

    /** Swagger에서 관리자 6개 API의 Bearer 인증·성공 응답과 실제 반려 입력을 확인한다. */
    @Test void documentsAdminApiAndHidesAuthenticationParameter() throws Exception {
        JsonNode document = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        for (String path : List.of(PATH, PATH + "/summary", PATH + "/{id}", PATH + "/{id}/approve", PATH + "/{id}/reject", PATH + "/{id}/cancel-rejection")) {
            JsonNode operation = document.path("paths").path(path).path(path.endsWith("approve") || path.endsWith("reject") || path.endsWith("cancel-rejection") ? "post" : "get");
            assertThat(operation.path("security").get(0).has("bearerAuth")).isTrue();
            assertThat(operation.path("responses").has("200")).isTrue();
            assertThat(operation.path("responses").has("401")).isTrue();
            assertThat(operation.path("responses").has("403")).isTrue();
            assertThat(operation.path("responses").has("503")).isTrue();
            for (JsonNode parameter : operation.path("parameters")) assertThat(parameter.path("name").asText()).isNotEqualTo("authentication");
        }
        assertThat(document.path("components").path("schemas").path("Rejection").path("required").get(0).asText()).isEqualTo("rejectionReason");
    }

    /** 반려 취소 Swagger가 본문 없는 요청·UUID·전용 응답·상태 충돌을 정확히 안내한다. */
    @Test void documentsRejectionCancellationContract() throws Exception {
        JsonNode document = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        JsonNode operation = document.path("paths").path(PATH + "/{id}/cancel-rejection").path("post");
        assertThat(operation.path("summary").asText()).isEqualTo("관리자 병원 가입 반려 취소");
        assertThat(operation.has("requestBody")).isFalse();
        assertThat(operation.path("parameters").size()).isEqualTo(1);
        JsonNode id = operation.path("parameters").get(0);
        assertThat(id.path("name").asText()).isEqualTo("id");
        assertThat(id.path("in").asText()).isEqualTo("path");
        assertThat(id.path("required").asBoolean()).isTrue();
        assertThat(id.path("schema").path("format").asText()).isEqualTo("uuid");
        JsonNode response = operation.path("responses").path("200").path("content").elements().next().path("schema");
        assertThat(response.path("$ref").asText()).isEqualTo("#/components/schemas/HospitalRejectionCancellationResult");
        JsonNode properties = document.path("components").path("schemas").path("HospitalRejectionCancellationResult").path("properties");
        assertThat(properties.size()).isEqualTo(2);
        assertThat(properties.has("id")).isTrue(); assertThat(properties.has("status")).isTrue();
        assertThat(properties.path("status").path("description").asText()).contains("PENDING");
        for (String status : List.of("400", "404", "409")) assertThat(operation.path("responses").has(status)).isTrue();
        assertThat(operation.path("responses").path("409").path("description").asText()).contains("APPLICATION_NOT_REJECTED");
    }

    /** 실제 병원 소속 검사 기능을 확인할 테스트 전용 컨트롤러를 등록한다. */
    @TestConfiguration static class ScopeConfiguration {
        /** 승인 후 권한을 검사할 테스트 경로에 실제 소속 검사 기능을 연결한다. */
        @Bean ApprovalScopeController approvalScopeController(HospitalAccess access) { return new ApprovalScopeController(access); }
    }
    /** 운영 API가 아닌 테스트 전용 경로이며 Swagger에서도 제외한다. */
    @RestController @Hidden static class ApprovalScopeController {
        private final HospitalAccess access;
        /** 실제 병원 소속 검사 기능을 연결한다. */
        ApprovalScopeController(HospitalAccess access) { this.access = access; }
        /** 승인된 본인 병원 요청만 통과하는지 확인한다. */
        @GetMapping("/api/v1/hospital/{hospitalId}/approval-scope-check")
        Map<String, Boolean> scope(AccountAuthenticationToken authentication, @PathVariable UUID hospitalId) {
            access.requireOwnHospital(authentication, hospitalId); return Map.of("allowed", true);
        }
    }
}
