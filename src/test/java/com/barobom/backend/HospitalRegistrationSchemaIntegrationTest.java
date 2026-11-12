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

    private void assertSqlViolation(ThrowingCallable action, int expectedCode) {
        Throwable failure = catchThrowable(action);
        assertThat(failure).isInstanceOf(DataAccessException.class);
        while (failure.getCause() != null) failure = failure.getCause();
        assertThat(failure).isInstanceOfSatisfying(SQLException.class,
                sql -> assertThat(sql.getErrorCode()).isEqualTo(expectedCode));
    }

    private HospitalInformation information(String businessNumber) {
        return new HospitalInformation("테스트병원", "INTERNAL_MEDICINE", businessNumber,
                "서울특별시 중구 세종대로 110", "테스트용 3층", "0200000000");
    }
    private UserAccount applicant() {
        return accounts.saveAndFlush(UserAccount.hospitalApplicant(UUID.randomUUID() + "@example.invalid",
                "test-only-placeholder", "가상 담당자"));
    }
    private HospitalSignupApplication application() {
        return applications.saveAndFlush(HospitalSignupApplication.submit(applicant().getId(),
                information("0000000000"), "v1", Instant.now()));
    }
    private Hospital hospital() {
        return hospitals.saveAndFlush(Hospital.register(information("0000000000")));
    }
    private UUID parent(String table) {
        return table.equals("hospital_application_hours") ? application().getId() : hospital().getId();
    }
    private void insertHours(String table, UUID parent, int day, int closed,
            String open, String close, String breakStart, String breakEnd) {
        String ownerColumn = table.equals("hospital_application_hours") ? "application_id" : "hospital_id";
        jdbc.update("insert into barobom." + table + " (" + ownerColumn
                + ",day_of_week,closed,open_time,close_time,break_start,break_end) values (?,?,?,?,?,?,?)",
                parent.toString(), day, closed, open, close, breakStart, breakEnd);
    }
    @Test void persistsPendingApplicationAndAddressWithoutCreatingHospital() {
        long hospitalCount = hospitals.count();
        UserAccount account = applicant();
        HospitalSignupApplication application = applications.saveAndFlush(HospitalSignupApplication.submit(
                account.getId(), information("0000000000"), "v1", Instant.now()));
        applicationHours.saveAndFlush(HospitalApplicationHours.of(application.getId(), 1,
                OperatingHours.openDay(LocalTime.of(9, 0), LocalTime.of(18, 0),
                        LocalTime.of(13, 0), LocalTime.of(14, 0))));
        applicationHours.saveAndFlush(HospitalApplicationHours.of(application.getId(), 7, OperatingHours.closedDay()));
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
        assertThat(hospitals.count()).isEqualTo(hospitalCount);
        assertThat(applicationHours.findById(new WeeklyHoursId(application.getId(), 1)).orElseThrow()
                .getHours().getBreakEnd()).isEqualTo(LocalTime.of(14, 0));
        assertThat(applicationHours.findById(new WeeklyHoursId(application.getId(), 7)).orElseThrow()
                .getHours().isClosed()).isTrue();
    }
    @Test void persistsHospitalAndOperatingHoursWithoutGeocoding() {
        Hospital hospital = hospital();
        operatingHours.saveAndFlush(HospitalOperatingHours.of(hospital.getId(), 2,
                OperatingHours.openDay(LocalTime.of(9, 0), LocalTime.of(18, 0), null, null)));
        operatingHours.saveAndFlush(HospitalOperatingHours.of(hospital.getId(), 7, OperatingHours.closedDay()));
        entities.clear();
        assertThat(hospitals.findById(hospital.getId()).orElseThrow().getInformation().getAddress())
                .isEqualTo("서울특별시 중구 세종대로 110");
        assertThat(operatingHours.findById(new WeeklyHoursId(hospital.getId(), 2)).orElseThrow()
                .getHours().getOpenTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(operatingHours.findById(new WeeklyHoursId(hospital.getId(), 7)).orElseThrow()
                .getHours().isClosed()).isTrue();
        assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema='barobom'"
                + " and table_name in ('hospitals','hospital_signup_applications')", String.class))
                .doesNotContain("latitude", "longitude");
    }
    @Test void rejectsDuplicateBusinessNumberAndApplicant() {
        Hospital hospital = hospital();
        assertSqlViolation(() -> jdbc.update("insert into barobom.hospitals"
                + " (id,name,department_code,business_registration_number,address,phone_number) values (?,?,?,?,?,?)",
                UUID.randomUUID().toString(), "가상 중복병원", "INTERNAL_MEDICINE",
                hospital.getInformation().getBusinessRegistrationNumber(), "가상 주소", "0200000000"), 1062);
        HospitalSignupApplication application = application();
        assertSqlViolation(() -> jdbc.update("insert into barobom.hospital_signup_applications"
                + " (id,applicant_account_id,hospital_name,department_code,business_registration_number,address,"
                + "hospital_phone_number,hospital_info_agreement_version,hospital_info_agreed_at) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), application.getApplicantAccountId().toString(), "가상 중복신청",
                "INTERNAL_MEDICINE", "0000000000", "가상 주소", "0200000000", "v1", Instant.now()), 1062);
    }
    @Test void rejectsMissingReferencesAndHospitalLinkOnPatient() {
        UserAccount account = accounts.saveAndFlush(UserAccount.patient(UUID.randomUUID() + "@example.invalid",
                "test-only-placeholder", "가상 환자"));
        UUID pendingAccountId = applicant().getId();
        assertSqlViolation(() -> jdbc.update("update barobom.user_accounts set hospital_id=? where id=?",
                UUID.randomUUID().toString(), pendingAccountId.toString()), 1452);
        UUID hospitalId = hospital().getId();
        assertSqlViolation(() -> jdbc.update("update barobom.user_accounts set hospital_id=? where id=?",
                hospitalId.toString(), account.getId().toString()), 3819);
        HospitalSignupApplication application = application();
        assertSqlViolation(() -> jdbc.update("update barobom.hospital_signup_applications set applicant_account_id=? where id=?",
                UUID.randomUUID().toString(), application.getId().toString()), 1452);
        for (String table : new String[]{"hospital_application_hours", "hospital_operating_hours"}) {
            assertSqlViolation(() -> insertHours(table, UUID.randomUUID(), 1, 1, null, null, null, null), 1452);
        }
    }
    @Test void requiresConsentVersionAndTimestampTogether() {
        UserAccount account = applicant();
        for (String column : new String[]{"terms_version", "privacy_version"}) {
            assertSqlViolation(() -> jdbc.update("update barobom.user_accounts set " + column + "='v1' where id=?",
                    account.getId().toString()), 3819);
        }
        jdbc.update("update barobom.user_accounts set phone_number=?, terms_version='v1', terms_agreed_at=CURRENT_TIMESTAMP(6),"
                + " privacy_version='v1', privacy_agreed_at=CURRENT_TIMESTAMP(6) where id=?",
                "01000000000", account.getId().toString());
        entities.clear();
        UserAccount loaded = accounts.findById(account.getId()).orElseThrow();
        assertThat(loaded.getPhoneNumber()).isEqualTo("01000000000");
        assertThat(loaded.getTermsVersion()).isEqualTo("v1");
        assertThat(loaded.getTermsAgreedAt()).isNotNull();
        assertThat(loaded.getPrivacyVersion()).isEqualTo("v1");
        assertThat(loaded.getPrivacyAgreedAt()).isNotNull();
    }
    @ParameterizedTest
    @ValueSource(strings = {"status='UNKNOWN'", "status='APPROVED'", "status='REJECTED'",
            "rejection_reason='사유'", "reviewed_at=CURRENT_TIMESTAMP(6)"})
    void rejectsIncompleteOrContradictoryReviewState(String assignments) {
        UUID id = application().getId();
        assertSqlViolation(() -> jdbc.update("update barobom.hospital_signup_applications set " + assignments + " where id=?",
                id.toString()), 3819);
    }
    @Test void storesCompleteApprovalAndRejectionStates() {
        UUID reviewer = UUID.randomUUID();
        jdbc.update("insert into barobom.user_accounts (id,email,password_hash,name,role) values (?,?,?,?,?)",
                reviewer.toString(), reviewer + "@example.invalid", "test-only-placeholder", "가상 관리자", "SYSTEM_ADMIN");
        HospitalSignupApplication approved = application();
        UUID hospitalId = hospital().getId();
        jdbc.update("update barobom.hospital_signup_applications set status='APPROVED',reviewed_by=?,"
                + "reviewed_at=CURRENT_TIMESTAMP(6),approved_hospital_id=? where id=?",
                reviewer.toString(), hospitalId.toString(), approved.getId().toString());
        HospitalSignupApplication rejected = application();
        assertSqlViolation(() -> jdbc.update("update barobom.hospital_signup_applications set status='REJECTED',"
                + "reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP(6),rejection_reason='   ' where id=?",
                reviewer.toString(), rejected.getId().toString()), 3819);
        jdbc.update("update barobom.hospital_signup_applications set status='REJECTED',reviewed_by=?,"
                + "reviewed_at=CURRENT_TIMESTAMP(6),rejection_reason=? where id=?",
                reviewer.toString(), "가상 반려 사유", rejected.getId().toString());
        entities.clear();
        assertThat(applications.findById(approved.getId()).orElseThrow().getApprovedHospitalId()).isEqualTo(hospitalId);
        assertThat(applications.findById(rejected.getId()).orElseThrow().getStatus()).isEqualTo(HospitalApplicationStatus.REJECTED);
    }
    @ParameterizedTest
    @ValueSource(strings = {"hospital_application_hours", "hospital_operating_hours"})
    void rejectsDuplicateWeekday(String table) {
        UUID owner = parent(table);
        insertHours(table, owner, 1, 1, null, null, null, null);
        assertSqlViolation(() -> insertHours(table, owner, 1, 1, null, null, null, null), 1062);
    }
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
        return Stream.of("hospital_application_hours", "hospital_operating_hours").flatMap(table ->
                Stream.of(cases).map(c -> Arguments.of(table, c[0], c[1], c[2], c[3], c[4], c[5])));
    }
    @ParameterizedTest
    @MethodSource("invalidHours")
    void rejectsInvalidWeeklyHours(String table, int day, int closed, String open, String close,
            String breakStart, String breakEnd) {
        UUID owner = parent(table);
        assertSqlViolation(() -> insertHours(table, owner, day, closed, open, close, breakStart, breakEnd), 3819);
    }
}
