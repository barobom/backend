package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.*;
import com.barobom.backend.hospital.*;
import com.barobom.backend.hospital.registration.*;
import com.fasterxml.jackson.databind.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/** 실제 MySQL과 HTTP 요청으로 병원 신청의 원자성·입력 검증·본인 조회 권한을 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class HospitalRegistrationIntegrationTest {
    private static final String PATH = "/api/v1/hospital-applications";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicInteger BUSINESS_SEQUENCE = new AtomicInteger(800_000);
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired HospitalRepository hospitals;
    @Autowired PasswordEncoder passwords;
    @Autowired HospitalRegistrationService registrations;
    // 저장 실패 실험 한 건에서만 일정 저장을 실패시킨다. 다른 호출은 실제 Repository를 사용한다.
    @MockitoSpyBean HospitalApplicationHoursRepository schedules;

    /** 테스트용 가상 이메일을 매번 다르게 만든다. */
    private String email() { return UUID.randomUUID() + "@example.invalid"; }

    /** 실사업자 정보와 관계없는 형식 확인용 번호를 만든다. */
    private String businessNumber() { return "000" + String.format(Locale.ROOT, "%07d", BUSINESS_SEQUENCE.incrementAndGet()); }

    /** 평일·토요일 진료와 일요일 휴무인 월~일 일정 요청을 만든다. */
    private List<Map<String, Object>> hours() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            Map<String, Object> input = new HashMap<>();
            input.put("dayOfWeek", day); input.put("closed", day == 7);
            if (day != 7) input.putAll(Map.of("openTime", "09:00", "closeTime", "18:30", "breakStart", "13:00", "breakEnd", "14:00"));
            result.add(input);
        }
        return result;
    }

    /** 두 화면의 입력을 합친 정상 병원 가입 신청을 만든다. */
    private Map<String, Object> submission(String email) {
        Map<String, Object> agreements = new HashMap<>(Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1"));
        Map<String, Object> account = new HashMap<>(Map.of("email", email, "password", PASSWORD,
                "name", "가상 담당자", "phoneNumber", "010-0000-0000", "agreements", agreements));
        Map<String, Object> hospital = new HashMap<>(Map.of("name", "가상 병원", "departmentCode", "INTERNAL_MEDICINE",
                "latitude", 37.4765, "longitude", 126.9816, "businessRegistrationNumber", businessNumber(), "address", "가상 주소 1", "addressDetail", "가상 3층", "phoneNumber", "02-000-0000"));
        return new HashMap<>(Map.of("account", account, "hospital", hospital, "operatingHours", hours(),
                "hospitalInfoAgreement", new HashMap<>(Map.of("agreed", true, "version", "v1"))));
    }

    /** 중첩 요청에서 검증할 입력을 찾아 수정할 수 있게 한다. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> object(Map<String, Object> input, String path) {
        Map<String, Object> value = input;
        if (!path.isEmpty()) for (String key : path.split("\\.")) value = (Map<String, Object>) value.get(key);
        return value;
    }

    /** JSON 요청을 보내며 응답 본문을 로그에 출력하지 않는다. */
    private org.springframework.test.web.servlet.ResultActions submit(Map<String, Object> input) throws Exception {
        return mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(input)));
    }

    /** 저장 전 검증 실패와 담당자 계정 미생성을 함께 확인한다. */
    private void rejects(String email, Map<String, Object> input, String code) throws Exception {
        submit(input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
        assertThat(accounts.findByEmail(email)).isEmpty();
    }

    /** 공통 로그인에서 받은 토큰을 메모리에서만 사용한다. */
    private String login(String email) throws Exception {
        byte[] body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body).path("accessToken").asText();
    }

    /** 신청서가 없는 병원 계정 또는 권한 검사용 가상 계정을 준비한다. */
    private UserAccount account(Role role) {
        UserAccount account = accounts.saveAndFlush(UserAccount.hospitalApplicant(email(), passwords.encode(PASSWORD),
                "가상 계정", "01000000000", "v1", "v1", Instant.now()));
        if (role != Role.HOSPITAL_ADMIN) jdbc.update("update barobom.user_accounts set role=? where id=?", role.name(), account.getId().toString());
        return account;
    }

    /** 신청 정보·동의·일정이 함께 저장되고 승인 전 본인 조회까지 가능한지 확인한다. */
    @Test void storesApplicationAndAllowsPendingApplicantToReadOwnRequest() throws Exception {
        // 1. 공백·하이픈과 정렬되지 않은 일정을 포함한 가상 입력을 준비한다.
        String email = email();
        Map<String, Object> input = submission(" " + email.toUpperCase(Locale.ROOT) + " ");
        object(input, "account").put("name", " 가상 담당자 ");
        object(input, "hospital").put("name", " 가상 병원 ");
        object(input, "hospital").put("address", " 가상 주소 1 ");
        String number = (String) object(input, "hospital").get("businessRegistrationNumber");
        object(input, "hospital").put("businessRegistrationNumber", number.substring(0, 3) + "-" + number.substring(3, 5) + "-" + number.substring(5));
        List<Map<String, Object>> hours = hours(); Collections.reverse(hours); input.put("operatingHours", hours);
        // 카카오 좌표처럼 소수 자릿수가 긴 값은 소수 7자리로 반올림해 저장한다.
        object(input, "hospital").put("latitude", 37.47651235); object(input, "hospital").put("longitude", 126.98160004);
        Instant before = Instant.now().minusSeconds(1);
        // 2. 승인 대기로 접수되고 비밀번호·토큰·동의 기록을 반환하지 않는지 확인한다.
        byte[] body = submit(input).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.applicant.email").value(email)).andExpect(jsonPath("$.applicant.name").value("가상 담당자"))
                .andExpect(jsonPath("$.applicant.phoneNumber").value("01000000000"))
                .andExpect(jsonPath("$.hospital.phoneNumber").value("020000000"))
                .andExpect(jsonPath("$.hospital.businessRegistrationNumber").value(number))
                .andExpect(jsonPath("$.hospital.address").value("가상 주소 1"))
                .andExpect(jsonPath("$.hospital.addressDetail").value("가상 3층"))
                .andExpect(jsonPath("$.operatingHours[0].dayOfWeek").value(1))
                .andExpect(jsonPath("$.operatingHours[6].closed").value(true))
                .andExpect(jsonPath("$.submittedAt").isNotEmpty()).andExpect(jsonPath("$.hospitalId").isEmpty())
                .andExpect(jsonPath("$.reviewedAt").isEmpty()).andExpect(jsonPath("$.rejectionReason").isEmpty())
                .andExpect(jsonPath("$.account").doesNotExist()).andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.applicant.password").doesNotExist()).andExpect(jsonPath("$.applicant.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.hospitalInfoAgreement").doesNotExist())
                .andExpect(jsonPath("$.hospital.latitude").value(37.4765124)).andExpect(jsonPath("$.hospital.longitude").value(126.9816))
                .andReturn().getResponse().getContentAsByteArray();
        String applicationId = json.readTree(body).path("id").asText();
        // 3. 실제 DB의 계정·신청·일정과 서버 동의 시각을 확인한다.
        UserAccount applicant = accounts.findByEmail(email).orElseThrow();
        assertThat(applicant.getRole()).isEqualTo(Role.HOSPITAL_ADMIN);
        assertThat(applicant.getHospitalId()).isNull();
        assertThat(passwords.matches(PASSWORD, applicant.getPasswordHash())).isTrue();
        assertThat(applicant.getTermsVersion()).isEqualTo("v1");
        assertThat(applicant.getPrivacyVersion()).isEqualTo("v1");
        assertThat(applicant.getTermsAgreedAt()).isBetween(before, Instant.now().plusSeconds(1));
        assertThat(applicant.getPrivacyAgreedAt()).isEqualTo(applicant.getTermsAgreedAt());
        Map<String, Object> agreement = jdbc.queryForMap("select hospital_info_agreement_version,hospital_info_agreed_at from barobom.hospital_signup_applications where id=?", applicationId);
        assertThat(agreement.get("hospital_info_agreement_version")).isEqualTo("v1");
        Map<String, Object> coordinates = jdbc.queryForMap("select latitude,longitude from barobom.hospital_signup_applications where id=?", applicationId);
        assertThat(coordinates.get("latitude")).isEqualTo(new java.math.BigDecimal("37.4765124"));
        assertThat(coordinates.get("longitude")).isEqualTo(new java.math.BigDecimal("126.9816000"));
        assertThat(((java.sql.Timestamp) agreement.get("hospital_info_agreed_at")).toInstant()).isEqualTo(applicant.getTermsAgreedAt());
        assertThat(schedules.findByIdOwnerIdOrderByIdDayOfWeekAsc(UUID.fromString(applicationId))).hasSize(7);
        assertThat(hospitals.existsByInformationBusinessRegistrationNumber(number)).isFalse();
        // 4. 공통 로그인 후 본인 조회는 허용하고 병원 관리 접근은 차단한다.
        String token = login(email);
        mvc.perform(get(PATH + "/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(applicationId)).andExpect(jsonPath("$.operatingHours[0].openTime").value("09:00"));
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("HOSPITAL_ADMIN")).andExpect(jsonPath("$.approvalStatus").value("PENDING"));
        mvc.perform(get("/api/v1/hospital/" + UUID.randomUUID() + "/scope-check").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("HOSPITAL_APPROVAL_REQUIRED"));
    }

    /** 목록에서 받은 10개 코드가 가입 API에서 허용되고 DB·조회 응답에도 같은 문자열로 남는지 확인한다. */
    @ParameterizedTest
    @ValueSource(strings = {"INTERNAL_MEDICINE", "PEDIATRICS", "ENT", "DERMATOLOGY", "ORTHOPEDICS",
            "FAMILY_MEDICINE", "OPHTHALMOLOGY", "DENTISTRY", "NEUROLOGY", "UROLOGY"})
    void acceptsAgreedDepartmentCodes(String code) throws Exception {
        // 1. 공개 진료과 목록에서 코드를 받아 실제 가입 API로 접수한다.
        String listedCode = json.readTree(mvc.perform(get("/api/v1/departments")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray()).findValuesAsText("code").stream()
                .filter(code::equals).findFirst().orElseThrow();
        String email = email(); Map<String, Object> input = submission(email);
        object(input, "hospital").put("departmentCode", listedCode);
        byte[] response = submit(input).andExpect(status().isCreated())
                .andExpect(jsonPath("$.hospital.departmentCode").value(code))
                .andReturn().getResponse().getContentAsByteArray();
        // 2. enum 순서가 아니라 코드 문자열을 저장하고 본인 조회에서도 같은 값을 반환한다.
        String id = json.readTree(response).path("id").asText();
        assertThat(jdbc.queryForObject("select department_code from barobom.hospital_signup_applications where id=?", String.class, id))
                .isEqualTo(code);
        mvc.perform(get(PATH + "/me").header("Authorization", "Bearer " + login(email)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hospital.departmentCode").value(code));
    }

    /** 목록 밖 코드·누락·숫자 enum 순서 등의 잘못된 가입 입력이다. */
    static Stream<Arguments> invalidDepartmentCodes() {
        return Stream.of(Arguments.of((Object) null), Arguments.of(""), Arguments.of(" "), Arguments.of("CARDIOLOGY"),
                Arguments.of("internal_medicine"), Arguments.of(0), Arguments.of("0"), Arguments.of(true));
    }

    /** 허용되지 않은 진료과는 400으로 거절하고 계정을 만들지 않는다. */
    @ParameterizedTest @MethodSource("invalidDepartmentCodes")
    void rejectsUnsupportedDepartmentCodes(Object value) throws Exception {
        String email = email(); Map<String, Object> input = submission(email);
        object(input, "hospital").put("departmentCode", value);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 대표 전화에 지역번호·휴대전화·0507 번호의 허용 형식이 적용되는지 확인한다. */
    @ParameterizedTest
    @ValueSource(strings = {"020000000", "031-000-0000", "010-0000-0000", "0507-0000-0000"})
    void acceptsDomesticHospitalPhoneFormats(String phone) throws Exception {
        Map<String, Object> input = submission(email()); object(input, "hospital").put("phoneNumber", phone);
        submit(input).andExpect(status().isCreated()).andExpect(jsonPath("$.hospital.phoneNumber").value(phone.replace("-", "")));
    }

    /** 병원 입력과 중첩 계정 입력에서 잘못된 형식·길이의 사례를 제공한다. */
    static Stream<Arguments> invalidFields() {
        return Stream.of(Arguments.of("hospital", "name", " "), Arguments.of("hospital", "name", "x".repeat(101)),
                Arguments.of("hospital", "departmentCode", "내과"), Arguments.of("hospital", "departmentCode", "x".repeat(31)),
                Arguments.of("hospital", "businessRegistrationNumber", "000000000"), Arguments.of("hospital", "businessRegistrationNumber", "000-000-0000"),
                Arguments.of("hospital", "address", " "), Arguments.of("hospital", "address", "x".repeat(256)),
                Arguments.of("hospital", "addressDetail", "x".repeat(101)), Arguments.of("hospital", "phoneNumber", "+82200000000"),
                Arguments.of("hospital", "phoneNumber", "02 000 0000"), Arguments.of("account", "email", "invalid"),
                Arguments.of("account", "name", " "), Arguments.of("account", "phoneNumber", "01100000000"),
                Arguments.of("account", "password", "short"), Arguments.of("account", "password", "가".repeat(25)));
    }

    /** null·범위 밖·숫자가 아닌 좌표 사례다. */
    static Stream<Arguments> invalidCoordinates() {
        return Stream.of(Arguments.of("latitude", null), Arguments.of("longitude", null),
                Arguments.of("latitude", 90.0000001), Arguments.of("latitude", -91), Arguments.of("longitude", 180.5),
                Arguments.of("longitude", -181), Arguments.of("latitude", "북위"));
    }

    /** 좌표가 없거나 WGS84 범위를 벗어나면 계정을 저장하기 전에 거절한다. */
    @ParameterizedTest(name = "{index}: {0}={1}") @MethodSource("invalidCoordinates")
    void rejectsInvalidCoordinates(String field, Object value) throws Exception {
        String email = email(); Map<String, Object> input = submission(email); object(input, "hospital").put(field, value);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 위도·경도를 아예 보내지 않은 이전 형식의 요청도 거절한다. */
    @Test void rejectsSubmissionWithoutCoordinates() throws Exception {
        String email = email(); Map<String, Object> input = submission(email);
        object(input, "hospital").remove("latitude"); object(input, "hospital").remove("longitude");
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 잘못된 병원·담당자 정보는 계정을 저장하기 전에 거절한다. */
    @ParameterizedTest(name = "{index}: {0}.{1}") @MethodSource("invalidFields")
    void rejectsInvalidField(String parent, String field, String value) throws Exception {
        String email = email(); Map<String, Object> input = submission(email); object(input, parent).put(field, value);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 필수 최상위 입력의 누락과 null 사례를 각각 만든다. */
    static Stream<Arguments> missingSections() {
        return Stream.of("account", "hospital", "hospitalInfoAgreement", "operatingHours")
                .flatMap(field -> Stream.of(Arguments.of(field, false), Arguments.of(field, true)));
    }

    /** 정보 입력·일정·동의 중 어느 부분이 없어도 불완전한 계정을 만들지 않는다. */
    @ParameterizedTest @MethodSource("missingSections")
    void rejectsMissingSection(String field, boolean explicitNull) throws Exception {
        String email = email(); Map<String, Object> input = submission(email);
        if (explicitNull) input.put(field, null); else input.remove(field);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 중첩된 필수 입력과 세 필수 동의가 실제로 검증되는지 확인한다. */
    @ParameterizedTest
    @CsvSource({"account,phoneNumber", "account,agreements", "hospital,name", "hospital,phoneNumber",
            "hospitalInfoAgreement,agreed", "hospitalInfoAgreement,version", "account.agreements,termsAgreed", "account.agreements,privacyVersion"})
    void rejectsMissingNestedField(String parent, String field) throws Exception {
        String email = email(); Map<String, Object> input = submission(email); object(input, parent).remove(field);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 이용약관·개인정보·병원 정보 동의 중 하나라도 거부하면 신청을 차단한다. */
    @ParameterizedTest
    @CsvSource({"account.agreements,termsAgreed", "account.agreements,privacyAgreed", "hospitalInfoAgreement,agreed"})
    void rejectsDeclinedConsent(String parent, String field) throws Exception {
        String email = email(); Map<String, Object> input = submission(email); object(input, parent).put(field, false);
        rejects(email, input, "INVALID_REQUEST");
    }

    /** 세 동의 중 하나라도 오래된 버전이면 다시 안내를 확인하도록 요청한다. */
    @ParameterizedTest
    @CsvSource({"account.agreements,termsVersion", "account.agreements,privacyVersion", "hospitalInfoAgreement,version"})
    void rejectsStaleConsentVersion(String parent, String field) throws Exception {
        String email = email(); Map<String, Object> input = submission(email); object(input, parent).put(field, "v0");
        rejects(email, input, "AGREEMENT_VERSION_MISMATCH");
    }

    /** 요일 수·중복·시간 순서·휴무·점심시간 오류별 입력을 만든다. */
    static Stream<String> invalidScheduleCases() {
        return Stream.of("empty", "sixDays", "eightDays", "duplicateDay", "zeroDay", "eighthDay", "nullDay", "nullClosed", "nullEntry",
                "closedWithOpen", "closedWithClose", "closedWithBreak", "missingOpen", "missingClose", "onlyBreakStart", "onlyBreakEnd",
                "reversedOpen", "equalOpen", "breakBeforeOpen", "breakAfterClose", "equalBreak", "reversedBreak",
                "hour24", "minute60", "shortTime", "secondsTime");
    }

    /** 불완전하거나 모순된 주간 일정은 저장 전 400으로 거절한다. */
    @ParameterizedTest @MethodSource("invalidScheduleCases")
    void rejectsInvalidWeeklySchedule(String scenario) throws Exception {
        String email = email(); Map<String, Object> input = submission(email); List<Map<String, Object>> hours = hours();
        Map<String, Object> day = hours.get(0), closed = hours.get(6);
        switch (scenario) {
            case "empty" -> hours.clear();
            case "sixDays" -> hours.remove(6);
            case "eightDays" -> hours.add(new HashMap<>(day));
            case "duplicateDay" -> hours.get(1).put("dayOfWeek", 1);
            case "zeroDay" -> day.put("dayOfWeek", 0);
            case "eighthDay" -> day.put("dayOfWeek", 8);
            case "nullDay" -> day.put("dayOfWeek", null);
            case "nullClosed" -> day.put("closed", null);
            case "nullEntry" -> hours.set(0, null);
            case "closedWithOpen" -> closed.put("openTime", "09:00");
            case "closedWithClose" -> closed.put("closeTime", "18:30");
            case "closedWithBreak" -> closed.putAll(Map.of("breakStart", "13:00", "breakEnd", "14:00"));
            case "missingOpen" -> day.remove("openTime");
            case "missingClose" -> day.remove("closeTime");
            case "onlyBreakStart" -> day.remove("breakEnd");
            case "onlyBreakEnd" -> day.remove("breakStart");
            case "reversedOpen" -> day.put("openTime", "19:00");
            case "equalOpen" -> day.put("openTime", "18:30");
            case "breakBeforeOpen" -> day.put("breakStart", "08:59");
            case "breakAfterClose" -> day.put("breakEnd", "18:31");
            case "equalBreak" -> day.put("breakStart", "14:00");
            case "reversedBreak" -> day.put("breakStart", "14:01");
            case "hour24" -> day.put("openTime", "24:00");
            case "minute60" -> day.put("openTime", "09:60");
            case "shortTime" -> day.put("openTime", "9:00");
            case "secondsTime" -> day.put("openTime", "09:00:00");
            default -> throw new IllegalArgumentException("알 수 없는 일정 사례");
        }
        input.put("operatingHours", hours); rejects(email, input, "INVALID_REQUEST");
    }

    /** 점심시간 생략과 진료 시작·종료 경계의 점심시간을 허용하는지 확인한다. */
    @ParameterizedTest @ValueSource(strings = {"none", "startBoundary", "endBoundary"})
    void acceptsOptionalBreakAndValidBoundaries(String scenario) throws Exception {
        Map<String, Object> input = submission(email()); List<Map<String, Object>> hours = hours(); Map<String, Object> day = hours.get(0);
        if (scenario.equals("none")) { day.remove("breakStart"); day.remove("breakEnd"); }
        else if (scenario.equals("startBoundary")) day.putAll(Map.of("breakStart", "09:00", "breakEnd", "10:00"));
        else day.putAll(Map.of("breakStart", "17:30", "breakEnd", "18:30"));
        input.put("operatingHours", hours); submit(input).andExpect(status().isCreated());
    }

    /** 클라이언트가 임의로 보낸 역할·승인 상태·동의 시각을 사용하지 않는지 확인한다. */
    @Test void ignoresClientRoleApprovalAndConsentTime() throws Exception {
        String email = email(); Map<String, Object> input = submission(email);
        input.put("status", "APPROVED"); input.put("hospitalId", UUID.randomUUID().toString());
        object(input, "account").put("role", "SYSTEM_ADMIN");
        object(input, "hospitalInfoAgreement").put("agreedAt", "2000-01-01T00:00:00Z");
        Instant before = Instant.now().minusSeconds(1);
        submit(input).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.hospitalId").isEmpty());
        UserAccount account = accounts.findByEmail(email).orElseThrow();
        assertThat(account.getRole()).isEqualTo(Role.HOSPITAL_ADMIN);
        assertThat(account.getHospitalId()).isNull();
        assertThat(account.getTermsAgreedAt()).isBetween(before, Instant.now().plusSeconds(1));
    }

    /** 같은 이메일로 재신청해도 기존 신청·연락처·일정이 바뀌지 않는지 확인한다. */
    @Test void duplicateEmailDoesNotOverwriteExistingApplication() throws Exception {
        String email = email(); Map<String, Object> input = submission(email);
        String id = json.readTree(submit(input).andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        object(input, "account").put("email", email.toUpperCase(Locale.ROOT));
        object(input, "account").put("phoneNumber", "01099999999");
        submit(input).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_EXISTS"));
        assertThat(accounts.findByEmail(email).orElseThrow().getPhoneNumber()).isEqualTo("01000000000");
        assertThat(schedules.findByIdOwnerIdOrderByIdDayOfWeekAsc(UUID.fromString(id))).hasSize(7);
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_signup_applications where applicant_account_id=?",
                Integer.class, accounts.findByEmail(email).orElseThrow().getId().toString())).isEqualTo(1);
    }

    /** 환자로 이미 사용 중인 이메일로 병원 계정을 만들 수 없는지 확인한다. */
    @Test void rejectsEmailAlreadyUsedByPatient() throws Exception {
        UserAccount patient = account(Role.PATIENT);
        submit(submission(patient.getEmail())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_EXISTS"));
        assertThat(accounts.findByEmail(patient.getEmail()).orElseThrow().getRole()).isEqualTo(Role.PATIENT);
    }

    /** 동시에 같은 이메일로 신청해도 계정·신청서 한 건과 일정 7행만 저장한다. */
    @Test void concurrentSubmissionCreatesOneCompleteApplication() throws Exception {
        String email = email(); Map<String, Object> input = submission(email);
        ExecutorService pool = Executors.newFixedThreadPool(2); CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<Integer> task = () -> { start.await(); return submit(input).andReturn().getResponse().getStatus(); };
            Future<Integer> first = pool.submit(task), second = pool.submit(task); start.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS))).containsExactlyInAnyOrder(201, 409);
            UserAccount account = accounts.findByEmail(email).orElseThrow();
            String id = jdbc.queryForObject("select id from barobom.hospital_signup_applications where applicant_account_id=?", String.class, account.getId().toString());
            assertThat(schedules.findByIdOwnerIdOrderByIdDayOfWeekAsc(UUID.fromString(id))).hasSize(7);
        } finally { pool.shutdownNow(); }
    }

    /** 승인된 병원과 같은 사업자 번호로 신청하면 담당자 계정도 만들지 않는다. */
    @Test void rejectsAlreadyRegisteredHospital() throws Exception {
        String email = email(); Map<String, Object> input = submission(email);
        String number = (String) object(input, "hospital").get("businessRegistrationNumber");
        hospitals.saveAndFlush(Hospital.register(new HospitalInformation("가상 기존 병원", "INTERNAL_MEDICINE", number, "가상 주소", null, "020000000")));
        submit(input).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOSPITAL_ALREADY_REGISTERED"));
        assertThat(accounts.findByEmail(email)).isEmpty();
    }

    /** 다른 이메일의 동일 사업자 신청은 접수하며 최종 중복 판단은 승인 단계에 맡긴다. */
    @Test void allowsSeparatePendingApplicationsForSameBusiness() throws Exception {
        Map<String, Object> first = submission(email()), second = submission(email());
        object(second, "hospital").put("businessRegistrationNumber", object(first, "hospital").get("businessRegistrationNumber"));
        submit(first).andExpect(status().isCreated()); submit(second).andExpect(status().isCreated());
    }

    /** 일정 저장만 실패시켜 이미 저장한 계정·신청서까지 실제 DB에서 롤백되는지 확인한다. */
    @Test void rollsBackAccountAndApplicationWhenScheduleStorageFails() throws Exception {
        String email = email(); long before = jdbc.queryForObject("select count(*) from barobom.hospital_signup_applications", Long.class);
        try {
            doThrow(new DataIntegrityViolationException("controlled schedule storage failure")).when(schedules).saveAllAndFlush(any());
            submit(submission(email)).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                    .andExpect(jsonPath("$.message").value("요청 처리 중 문제가 발생했습니다."));
            assertThat(accounts.findByEmail(email)).isEmpty();
            assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_signup_applications", Long.class)).isEqualTo(before);
        } finally { reset(schedules); }
    }

    /** 미로그인은 401, 환자·플랫폼 관리자는 본인 병원 신청 조회도 403인지 확인한다. */
    @Test void restrictsOwnApplicationToHospitalAccounts() throws Exception {
        mvc.perform(get(PATH + "/me")).andExpect(status().isUnauthorized());
        for (Role role : List.of(Role.PATIENT, Role.SYSTEM_ADMIN)) {
            mvc.perform(get(PATH + "/me").header("Authorization", "Bearer " + login(account(role).getEmail())))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(get(PATH + "/me").header("Authorization", "Bearer " + login(account(Role.HOSPITAL_ADMIN).getEmail())))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("APPLICATION_NOT_FOUND"));
    }

    /** 다른 신청 ID를 전달해도 본인 신청만 반환하고 임의 신청 조회 경로는 제공하지 않는다. */
    @Test void doesNotExposeAnotherApplicantsRequest() throws Exception {
        String first = email(), second = email();
        String ownId = json.readTree(submit(submission(first)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        String otherId = json.readTree(submit(submission(second)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        String token = login(first);
        mvc.perform(get(PATH + "/me").param("applicationId", otherId).param("accountId", accounts.findByEmail(second).orElseThrow().getId().toString())
                .header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ownId)).andExpect(jsonPath("$.applicant.email").value(first));
        mvc.perform(get(PATH + "/" + otherId).header("Authorization", "Bearer " + token)).andExpect(status().isNotFound());
    }

    /** 후속 승인 서비스 대신 테스트 DB 상태를 바꿔 기존 토큰으로 최신 심사 결과를 읽는지 확인한다. */
    @ParameterizedTest @ValueSource(strings = {"REJECTED", "APPROVED"})
    void reflectsReviewedStatusWithoutLoggingInAgain(String status) throws Exception {
        // 1. 실제 신청·로그인 API로 승인 대기 토큰을 준비한다.
        String email = email(); Map<String, Object> input = submission(email);
        String id = json.readTree(submit(input).andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        String token = login(email); UserAccount reviewer = account(Role.SYSTEM_ADMIN); String hospitalId = null;
        // 2. 아직 없는 관리자 승인 API를 호출한 것으로 가정하지 않고 테스트 DB에만 결과를 준비한다.
        if (status.equals("APPROVED")) {
            hospitalId = hospitals.saveAndFlush(Hospital.register(new HospitalInformation("가상 승인 병원", "INTERNAL_MEDICINE",
                    (String) object(input, "hospital").get("businessRegistrationNumber"), "가상 주소", null, "020000000"))).getId().toString();
            jdbc.update("update barobom.user_accounts set hospital_id=? where email=?", hospitalId, email);
        }
        jdbc.update("update barobom.hospital_signup_applications set status=?,reviewed_by=?,reviewed_at=UTC_TIMESTAMP(6),rejection_reason=?,approved_hospital_id=? where id=?",
                status, reviewer.getId().toString(), status.equals("REJECTED") ? "가상 정보 보완 안내" : null, hospitalId, id);
        // 3. 기존 토큰으로 새 심사 상태와 반려 사유·승인 소속을 확인한다.
        var response = mvc.perform(get(PATH + "/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(status)).andExpect(jsonPath("$.reviewedAt").isNotEmpty());
        if (status.equals("REJECTED")) response.andExpect(jsonPath("$.rejectionReason").value("가상 정보 보완 안내")).andExpect(jsonPath("$.hospitalId").isEmpty());
        else response.andExpect(jsonPath("$.hospitalId").value(hospitalId)).andExpect(jsonPath("$.rejectionReason").isEmpty());
    }

    /** 인증 시점의 소속과 현재 신청의 승인 결과가 다르면 병원 ID를 응답하지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"PENDING", "APPROVED"})
    void checksCurrentApplicationAgainstEarlierAccountProfile(String status) throws Exception {
        // 1. 실제 DB에 신청서를 만들고 인증 직후 상태가 바뀐 상황의 이전 프로필을 준비한다.
        String email = email();
        String id = json.readTree(submit(submission(email)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        UserAccount account = accounts.findByEmail(email).orElseThrow();
        AuthDtos.Account earlier = AuthDtos.Account.from(account, HospitalApplicationStatus.APPROVED, UUID.randomUUID(), com.barobom.backend.hospital.HospitalStatus.ACTIVE);
        // 2. 승인된 경우도 이전 프로필과 다른 병원에 연결된 현재 결과를 테스트 DB에 준비한다.
        if (status.equals("APPROVED")) {
            UUID hospitalId = hospitals.saveAndFlush(Hospital.register(new HospitalInformation("가상 변경 병원", "INTERNAL_MEDICINE",
                    businessNumber(), "가상 주소", null, "020000000"))).getId();
            jdbc.update("update barobom.user_accounts set hospital_id=? where id=?", hospitalId.toString(), account.getId().toString());
            jdbc.update("update barobom.hospital_signup_applications set status='APPROVED',reviewed_by=?,reviewed_at=UTC_TIMESTAMP(6),approved_hospital_id=? where id=?",
                    account(Role.SYSTEM_ADMIN).getId().toString(), hospitalId.toString(), id);
        }
        // 3. HTTP 인증 이후 호출되는 실제 조회 서비스가 이전 소속을 그대로 반환하지 않는지 확인한다.
        assertThat(registrations.own(earlier).hospitalId()).isNull();
    }

    /** 신규 가입의 진료과 제한과 기존 조회 응답의 문자열 계약을 문서에서도 분리한다. */
    @Test void documentsDepartmentEnumOnlyForSignup() throws Exception {
        var document = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        var schemas = document.path("components").path("schemas");
        assertThat(schemas.path("Submit").path("properties").path("hospital").path("$ref").asText())
                .isEqualTo("#/components/schemas/HospitalSignupInput");
        var signup = schemas.path("HospitalSignupInput");
        assertThat(signup.path("required")).anyMatch(value -> value.asText().equals("departmentCode"));
        JsonNode code = signup.path("properties").path("departmentCode");
        if (code.has("$ref")) code = document.at(code.path("$ref").asText().substring(1));
        List<String> allowed = new ArrayList<>();
        code.path("enum").forEach(value -> allowed.add(value.asText()));
        assertThat(allowed).containsExactlyInAnyOrder("INTERNAL_MEDICINE", "PEDIATRICS", "ENT", "DERMATOLOGY", "ORTHOPEDICS",
                "FAMILY_MEDICINE", "OPHTHALMOLOGY", "DENTISTRY", "NEUROLOGY", "UROLOGY");
        var historical = schemas.path("HospitalInput").path("properties").path("departmentCode");
        assertThat(historical.path("type").asText()).isEqualTo("string");
        assertThat(historical.has("enum")).isFalse();
    }

    /** 공개 동의 조회와 실행 Swagger에서 병원 신청·본인 조회 계약을 확인한다. */
    @Test void exposesPublicPolicyAndSwaggerWithoutAuthenticationParameter() throws Exception {
        mvc.perform(get(PATH + "/policy")).andExpect(status().isOk()).andExpect(jsonPath("$.termsVersion").value("v1"))
                .andExpect(jsonPath("$.privacyVersion").value("v1")).andExpect(jsonPath("$.hospitalInfoAgreementVersion").value("v1"));
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['" + PATH + "'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['" + PATH + "/me'].get.security[0].bearerAuth").exists())
                .andExpect(jsonPath("$.paths['" + PATH + "/me'].get.parameters").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.Submit.required", hasItems("account", "hospital", "hospitalInfoAgreement", "operatingHours")));
    }
}
