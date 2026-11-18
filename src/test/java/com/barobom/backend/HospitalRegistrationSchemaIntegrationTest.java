package com.barobom.backend;

import static org.assertj.core.api.Assertions.*;

import com.barobom.backend.auth.*;
import com.barobom.backend.hospital.*;
import com.barobom.backend.hospital.registration.*;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 실제 MySQL에서 신청/병원 매핑, 주소 보존, 외래 키와 심사·시간 제약을 검증한다. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class HospitalRegistrationSchemaIntegrationTest {
    @Autowired UserAccountRepository accounts;
    @Autowired HospitalRepository hospitals;
    @Autowired HospitalSignupApplicationRepository applications;
    @Autowired HospitalApplicationHoursRepository applicationHours;
    @Autowired HospitalOperatingHoursRepository operatingHours;
    @Autowired EntityManager entities;
    @Autowired JdbcTemplate jdbc;

    /** 저장 실패의 원인까지 확인해 예상한 MySQL 제약 위반인지 검증한다. */
    private void assertSqlViolation(ThrowingCallable action, int expectedCode) {
        // 1. 저장 시 발생한 예외를 가져온다.
        Throwable failure = catchThrowable(action);
        assertThat(failure).isInstanceOf(DataAccessException.class);
        // 2. Spring이 감싼 예외에서 실제 DB 오류를 찾는다.
        while (failure.getCause() != null) failure = failure.getCause();
        // 3. 중복=1062, 외래 키=1452, CHECK=3819인지 확인한다.
        assertThat(failure).isInstanceOfSatisfying(SQLException.class,
                sql -> assertThat(sql.getErrorCode()).isEqualTo(expectedCode));
    }

    /** 테스트에 사용할 가상 병원 정보를 만든다. */
    private HospitalInformation information(String businessNumber) {
        return new HospitalInformation("테스트병원", "INTERNAL_MEDICINE", businessNumber,
                "서울특별시 중구 세종대로 110", "테스트용 3층", "0200000000");
    }
    /** 병원이 연결되지 않은 가상 신청자 계정을 저장한다. */
    private UserAccount applicant() {
        return accounts.saveAndFlush(UserAccount.hospitalApplicant(UUID.randomUUID() + "@example.invalid",
                "test-only-placeholder", "가상 담당자", "01000000000", "v1", "v1", Instant.now()));
    }
    /** 가상 신청자와 병원 정보로 승인 대기 신청서를 저장한다. */
    private HospitalSignupApplication application() {
        return applications.saveAndFlush(HospitalSignupApplication.submit(applicant().getId(),
                information("0000000000"), "v1", Instant.now()));
    }
    /** 운영 일정 검증에 사용할 가상 병원을 저장한다. */
    private Hospital hospital() {
        return hospitals.saveAndFlush(Hospital.register(information("0000000000")));
    }
    /** 검증할 일정 테이블에 맞춰 부모 신청 또는 병원을 준비한다. */
    private UUID parent(String table) {
        return table.equals("hospital_application_hours") ? application().getId() : hospital().getId();
    }
    /** DB 제약을 직접 확인할 수 있도록 일정 한 행을 SQL로 저장한다. */
    private void insertHours(String table, UUID parent, int day, int closed,
            String open, String close, String breakStart, String breakEnd) {
        String ownerColumn = table.equals("hospital_application_hours") ? "application_id" : "hospital_id";
        jdbc.update("insert into barobom." + table + " (" + ownerColumn
                + ",day_of_week,closed,open_time,close_time,break_start,break_end) values (?,?,?,?,?,?,?)",
                parent.toString(), day, closed, open, close, breakStart, breakEnd);
    }
    /** 신청서·주소·일정을 저장해도 실제 병원은 생성되지 않는지 검증한다. */
    @Test void persistsPendingApplicationAndAddressWithoutCreatingHospital() {
        // 1. 신청 전 병원 수와 가상 신청자를 준비한다.
        long hospitalCount = hospitals.count();
        UserAccount account = applicant();
        // 2. 승인 대기 신청서와 진료일·휴무일을 저장한다.
        HospitalSignupApplication application = applications.saveAndFlush(HospitalSignupApplication.submit(
                account.getId(), information("0000000000"), "v1", Instant.now()));
        applicationHours.saveAndFlush(HospitalApplicationHours.of(application.getId(), 1,
                OperatingHours.openDay(LocalTime.of(9, 0), LocalTime.of(18, 0),
                        LocalTime.of(13, 0), LocalTime.of(14, 0))));
        applicationHours.saveAndFlush(HospitalApplicationHours.of(application.getId(), 7, OperatingHours.closedDay()));
        // 3. JPA 캐시를 비워 DB에서 읽은 값으로 검증한다.
        entities.clear();

        UserAccount loadedAccount = accounts.findById(account.getId()).orElseThrow();
        assertThat(loadedAccount.getRole()).isEqualTo(Role.HOSPITAL_ADMIN);
        assertThat(loadedAccount.getHospitalId()).isNull();
        assertThat(loadedAccount.getCreatedAt()).isNotNull();
        assertThat(loadedAccount.getUpdatedAt()).isNotNull();
        HospitalSignupApplication loaded = applications.findByApplicantAccountId(account.getId()).orElseThrow();
        assertThat(loaded.getStatus()).isEqualTo(HospitalApplicationStatus.PENDING);
        assertThat(loaded.getInformation().getAddress()).isEqualTo("서울특별시 중구 세종대로 110");
        assertThat(loaded.getInformation().getAddressDetail()).isEqualTo("테스트용 3층");
        assertThat(loaded.getHospitalInfoAgreedAt()).isNotNull();
        assertThat(loaded.getReviewedBy()).isNull();
        // 4. 실제 병원 수는 그대로이고 신청 일정만 저장됐는지 확인한다.
        assertThat(hospitals.count()).isEqualTo(hospitalCount);
        assertThat(applicationHours.findById(new WeeklyHoursId(application.getId(), 1)).orElseThrow()
                .getHours().getBreakEnd()).isEqualTo(LocalTime.of(14, 0));
        assertThat(applicationHours.findById(new WeeklyHoursId(application.getId(), 7)).orElseThrow()
                .getHours().isClosed()).isTrue();
    }
    /** 실제 병원 일정과 주소가 저장되고, 좌표 없이 만든 병원은 좌표가 NULL로 남는지 검증한다. */
    @Test void persistsHospitalAndOperatingHoursWithoutGeocoding() {
        // 1. 가상 병원과 진료일·휴무일을 저장한다.
        Hospital hospital = hospital();
        operatingHours.saveAndFlush(HospitalOperatingHours.of(hospital.getId(), 2,
                OperatingHours.openDay(LocalTime.of(9, 0), LocalTime.of(18, 0), null, null)));
        operatingHours.saveAndFlush(HospitalOperatingHours.of(hospital.getId(), 7, OperatingHours.closedDay()));
        // 2. DB에서 주소와 운영 시간을 다시 조회한다.
        entities.clear();
        assertThat(hospitals.findById(hospital.getId()).orElseThrow().getInformation().getAddress())
                .isEqualTo("서울특별시 중구 세종대로 110");
        assertThat(operatingHours.findById(new WeeklyHoursId(hospital.getId(), 2)).orElseThrow()
                .getHours().getOpenTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(operatingHours.findById(new WeeklyHoursId(hospital.getId(), 7)).orElseThrow()
                .getHours().isClosed()).isTrue();
        // 3. 서버는 주소를 좌표로 변환하지 않으므로 좌표 없이 만든 병원은 NULL로 남는다.
        assertThat(jdbc.queryForMap("select latitude,longitude from barobom.hospitals where id=?", hospital.getId().toString()).values())
                .containsOnlyNulls();
    }
    /** 좌표는 둘 다 있거나 둘 다 NULL이어야 하고 WGS84 범위 안이어야 한다. */
    @Test void requiresCoordinatePairWithinRange() {
        String id = hospital().getId().toString();
        // 1. 정상 좌표는 소수 7자리 그대로 저장된다.
        jdbc.update("update barobom.hospitals set latitude=?,longitude=? where id=?", "37.4765123", "126.9816000", id);
        assertThat(jdbc.queryForObject("select latitude from barobom.hospitals where id=?", java.math.BigDecimal.class, id))
                .isEqualTo(new java.math.BigDecimal("37.4765123"));
        // 2. 한쪽만 있거나 범위를 벗어나면 CHECK 위반이다.
        assertSqlViolation(() -> jdbc.update("update barobom.hospitals set latitude=37.5,longitude=null where id=?", id), 3819);
        assertSqlViolation(() -> jdbc.update("update barobom.hospitals set latitude=91,longitude=127 where id=?", id), 3819);
        assertSqlViolation(() -> jdbc.update("update barobom.hospitals set latitude=37.5,longitude=-181 where id=?", id), 3819);
        String applicationId = application().getId().toString();
        assertSqlViolation(() -> jdbc.update("update barobom.hospital_signup_applications set latitude=null,longitude=127 where id=?",
                applicationId), 3819);
    }
    /** 같은 사업자번호의 병원과 같은 계정의 중복 신청을 차단하는지 검증한다. */
    @Test void rejectsDuplicateBusinessNumberAndApplicant() {
        // 1. 이미 등록된 사업자번호로 병원을 다시 저장해 본다.
        Hospital hospital = hospital();
        assertSqlViolation(() -> jdbc.update("insert into barobom.hospitals"
                + " (id,name,department_code,business_registration_number,address,phone_number) values (?,?,?,?,?,?)",
                UUID.randomUUID().toString(), "가상 중복병원", "INTERNAL_MEDICINE",
                hospital.getInformation().getBusinessRegistrationNumber(), "가상 주소", "0200000000"), 1062);
        // 2. 이미 신청한 계정으로 두 번째 신청서를 저장해 본다.
        HospitalSignupApplication application = application();
        assertSqlViolation(() -> jdbc.update("insert into barobom.hospital_signup_applications"
                + " (id,applicant_account_id,hospital_name,department_code,business_registration_number,address,"
                + "hospital_phone_number,hospital_info_agreement_version,hospital_info_agreed_at) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), application.getApplicantAccountId().toString(), "가상 중복신청",
                "INTERNAL_MEDICINE", "0000000000", "가상 주소", "0200000000", "v1", Instant.now()), 1062);
    }
    /** 없는 부모 ID와 환자 계정의 병원 소속 연결을 차단하는지 검증한다. */
    @Test void rejectsMissingReferencesAndHospitalLinkOnPatient() {
        // 1. 병원 계정에 존재하지 않는 병원 ID를 연결해 본다.
        UserAccount account = accounts.saveAndFlush(UserAccount.patient(UUID.randomUUID() + "@example.invalid",
                "test-only-placeholder", "가상 환자", "01000000000", "v1", "v1", Instant.now()));
        UUID pendingAccountId = applicant().getId();
        assertSqlViolation(() -> jdbc.update("update barobom.user_accounts set hospital_id=? where id=?",
                UUID.randomUUID().toString(), pendingAccountId.toString()), 1452);
        // 2. 환자 계정에는 실제 존재하는 병원도 소속으로 연결할 수 없다.
        UUID hospitalId = hospital().getId();
        assertSqlViolation(() -> jdbc.update("update barobom.user_accounts set hospital_id=? where id=?",
                hospitalId.toString(), account.getId().toString()), 3819);
        // 3. 신청서와 일정이 존재하지 않는 부모를 참조하지 못하는지 확인한다.
        HospitalSignupApplication application = application();
        assertSqlViolation(() -> jdbc.update("update barobom.hospital_signup_applications set applicant_account_id=? where id=?",
                UUID.randomUUID().toString(), application.getId().toString()), 1452);
        for (String table : new String[]{"hospital_application_hours", "hospital_operating_hours"}) {
            assertSqlViolation(() -> insertHours(table, UUID.randomUUID(), 1, 1, null, null, null, null), 1452);
        }
    }
    /** 동의 버전과 시각은 함께 저장해야 하는지 검증한다. */
    @Test void requiresConsentVersionAndTimestampTogether() {
        // 1. 동의 기록이 없는 기존 계정 상태를 명시적으로 준비한 뒤 불완전한 저장을 확인한다.
        UserAccount account = applicant();
        jdbc.update("update barobom.user_accounts set terms_version=NULL,terms_agreed_at=NULL,privacy_version=NULL,privacy_agreed_at=NULL where id=?",
                account.getId().toString());
        for (String column : new String[]{"terms_version", "privacy_version"}) {
            assertSqlViolation(() -> jdbc.update("update barobom.user_accounts set " + column + "='v1' where id=?",
                    account.getId().toString()), 3819);
        }
        // 2. 전화번호와 완전한 동의 정보를 함께 저장한다.
        jdbc.update("update barobom.user_accounts set phone_number=?, terms_version='v1', terms_agreed_at=CURRENT_TIMESTAMP(6),"
                + " privacy_version='v1', privacy_agreed_at=CURRENT_TIMESTAMP(6) where id=?",
                "01000000000", account.getId().toString());
        // 3. 캐시를 비우고 저장된 값을 다시 확인한다.
        entities.clear();
        UserAccount loaded = accounts.findById(account.getId()).orElseThrow();
        assertThat(loaded.getPhoneNumber()).isEqualTo("01000000000");
        assertThat(loaded.getTermsVersion()).isEqualTo("v1");
        assertThat(loaded.getTermsAgreedAt()).isNotNull();
        assertThat(loaded.getPrivacyVersion()).isEqualTo("v1");
        assertThat(loaded.getPrivacyAgreedAt()).isNotNull();
    }
    /** 필수 심사 정보가 없거나 상태와 결과가 모순되면 차단되는지 검증한다. */
    @ParameterizedTest
    @ValueSource(strings = {"status='UNKNOWN'", "status='APPROVED'", "status='REJECTED'",
            "rejection_reason='사유'", "reviewed_at=CURRENT_TIMESTAMP(6)"})
    void rejectsIncompleteOrContradictoryReviewState(String assignments) {
        UUID id = application().getId();
        assertSqlViolation(() -> jdbc.update("update barobom.hospital_signup_applications set " + assignments + " where id=?",
                id.toString()), 3819);
    }
    /** 필수 정보가 갖춰진 승인·반려 상태는 저장되는지 검증한다. */
    @Test void storesCompleteApprovalAndRejectionStates() {
        // 1. 검토자로 사용할 가상 플랫폼 관리자 계정을 준비한다.
        UUID reviewer = UUID.randomUUID();
        jdbc.update("insert into barobom.user_accounts (id,email,password_hash,name,role) values (?,?,?,?,?)",
                reviewer.toString(), reviewer + "@example.invalid", "test-only-placeholder", "가상 관리자", "SYSTEM_ADMIN");
        // 2. 승인 서비스 호출이 아닌 직접 SQL로 심사 상태 제약을 확인한다.
        HospitalSignupApplication approved = application();
        UUID hospitalId = hospital().getId();
        jdbc.update("update barobom.hospital_signup_applications set status='APPROVED',reviewed_by=?,"
                + "reviewed_at=CURRENT_TIMESTAMP(6),approved_hospital_id=? where id=?",
                reviewer.toString(), hospitalId.toString(), approved.getId().toString());
        // 3. 공백 반려 사유는 차단하고 유효한 사유는 저장한다.
        HospitalSignupApplication rejected = application();
        assertSqlViolation(() -> jdbc.update("update barobom.hospital_signup_applications set status='REJECTED',"
                + "reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP(6),rejection_reason='   ' where id=?",
                reviewer.toString(), rejected.getId().toString()), 3819);
        jdbc.update("update barobom.hospital_signup_applications set status='REJECTED',reviewed_by=?,"
                + "reviewed_at=CURRENT_TIMESTAMP(6),rejection_reason=? where id=?",
                reviewer.toString(), "가상 반려 사유", rejected.getId().toString());
        // 4. DB에서 승인 병원과 반려 상태를 다시 확인한다.
        entities.clear();
        assertThat(applications.findById(approved.getId()).orElseThrow().getApprovedHospitalId()).isEqualTo(hospitalId);
        assertThat(applications.findById(rejected.getId()).orElseThrow().getStatus()).isEqualTo(HospitalApplicationStatus.REJECTED);
    }
    /** 같은 신청 또는 병원에 동일 요일을 중복 저장하지 못하는지 검증한다. */
    @ParameterizedTest
    @ValueSource(strings = {"hospital_application_hours", "hospital_operating_hours"})
    void rejectsDuplicateWeekday(String table) {
        UUID owner = parent(table);
        insertHours(table, owner, 1, 1, null, null, null, null);
        assertSqlViolation(() -> insertHours(table, owner, 1, 1, null, null, null, null), 1062);
    }
    /** 잘못된 요일·휴무·진료·점심시간 사례를 두 일정 테이블에 공통 제공한다. */
    static Stream<Arguments> invalidHours() {
        Object[][] cases = {
            {0, 1, null, null, null, null}, {8, 1, null, null, null, null},
            {1, 2, null, null, null, null}, {1, 1, "09:00", "18:00", null, null},
            {1, 0, "18:00", "09:00", null, null}, {1, 0, null, "18:00", null, null},
            {1, 0, "-01:00:00", "18:00", null, null}, {1, 0, "09:00", "25:00:00", null, null},
            {1, 0, "09:00", "18:00", "13:00", null},
            {1, 0, "09:00", "18:00", "08:00", "14:00"},
            {1, 0, "09:00", "18:00", "13:00", "13:00"}
        };
        // 같은 검증 사례를 신청 일정과 실제 운영 일정에 각각 적용한다.
        return Stream.of("hospital_application_hours", "hospital_operating_hours").flatMap(table ->
                Stream.of(cases).map(c -> Arguments.of(table, c[0], c[1], c[2], c[3], c[4], c[5])));
    }
    /** 전달받은 잘못된 일정이 DB CHECK 제약으로 차단되는지 검증한다. */
    @ParameterizedTest
    @MethodSource("invalidHours")
    void rejectsInvalidWeeklyHours(String table, int day, int closed, String open, String close,
            String breakStart, String breakEnd) {
        UUID owner = parent(table);
        assertSqlViolation(() -> insertHours(table, owner, day, closed, open, close, breakStart, breakEnd), 3819);
    }
}
