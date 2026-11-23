package com.barobom.backend;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.admin.hospital.*;
import com.barobom.backend.auth.*;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.hospital.*;
import com.barobom.backend.security.*;
import com.fasterxml.jackson.databind.*;
import io.swagger.v3.oas.annotations.Hidden;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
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
import org.springframework.test.web.servlet.*;
import org.springframework.web.bind.annotation.*;

/** 실제 MySQL·로그인·승인·관리 API로 검색과 이용 정지·해제 및 기존 토큰의 권한을 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Import(HospitalManagementIntegrationTest.ScopeConfiguration.class)
class HospitalManagementIntegrationTest {
    private static final String PATH = "/api/v1/admin/hospitals";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicLong BUSINESS = new AtomicLong(5000000000L);
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired PasswordEncoder passwords;
    @Autowired AccountProfileService profiles;
    @Autowired HospitalManagementService management;
    // 저장 실패 검증에서 한 번만 실패시키며 나머지 호출은 실제 MySQL을 사용한다.
    @MockitoSpyBean HospitalRepository hospitals;

    /** 테스트용 계정 식별자와 로그인 이메일이다. */
    private record Account(UUID id, String email) { }
    /** 실제 신청·승인으로 만들어진 담당자와 병원이다. */
    private record Membership(UUID applicationId, String email, UUID hospitalId) { }

    /** 공개 관리자 가입 없이 테스트 DB에만 역할을 준비한다. */
    private Account account(Role role) {
        var value = accounts.saveAndFlush(UserAccount.patient(UUID.randomUUID() + "@example.invalid", passwords.encode(PASSWORD),
                "가상 운영자", "01000000000", "v1", "v1", Instant.now()));
        if (role != Role.PATIENT) jdbc.update("update barobom.user_accounts set role=? where id=?", role.name(), value.getId().toString());
        return new Account(value.getId(), value.getEmail());
    }

    /** 실제 공통 로그인 결과를 반환하며 비밀번호·토큰은 출력하지 않는다. */
    private JsonNode loginResult(String email) throws Exception {
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD)))).andExpect(status().isOk()));
    }

    /** 실제 로그인 토큰을 메모리에서만 사용한다. */
    private String login(String email) throws Exception { return loginResult(email).path("accessToken").asText(); }

    /** 응답의 JSON을 읽되 실패 시 전체 요청·응답을 출력하지 않는다. */
    private JsonNode body(ResultActions result) throws Exception { return json.readTree(result.andReturn().getResponse().getContentAsByteArray()); }

    /** 목록만 검증할 때 계정과 무관한 가상 실제 병원을 준비한다. */
    private Hospital hospital(String name) {
        return hospitals.saveAndFlush(Hospital.register(new HospitalInformation(name, "INTERNAL_MEDICINE",
                Long.toString(BUSINESS.incrementAndGet()), "가상 기본 주소", "가상 3층", "02-000-0000")));
    }

    /** 실제 가입 신청·승인 API를 거쳐 병원 담당자와 소속을 연결한다. */
    private Membership membership(String adminToken) throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        var hours = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) hours.add(day == 7 ? Map.of("dayOfWeek", day, "closed", true)
                : Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:00"));
        var input = Map.of("account", Map.of("email", email, "password", PASSWORD, "name", "가상 담당자", "phoneNumber", "01000000000",
                "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1")),
                "hospital", Map.of("name", "가상 승인 병원", "departmentCode", "INTERNAL_MEDICINE", "latitude", 37.4765, "longitude", 126.9816, "businessRegistrationNumber", Long.toString(BUSINESS.incrementAndGet()),
                        "address", "가상 기본 주소", "phoneNumber", "02-000-0000"),
                "hospitalInfoAgreement", Map.of("agreed", true, "version", "v1"), "operatingHours", hours);
        JsonNode application = body(mvc.perform(post("/api/v1/hospital-applications").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(input))).andExpect(status().isCreated()));
        JsonNode approved = body(mvc.perform(post("/api/v1/admin/hospital-applications/" + application.path("id").asText() + "/approve")
                .header("Authorization", "Bearer " + adminToken)).andExpect(status().isOk()));
        return new Membership(UUID.fromString(application.path("id").asText()), email, UUID.fromString(approved.path("approvedHospitalId").asText()));
    }

    /** 관리자 상태 변경 API를 호출한다. */
    private ResultActions change(UUID id, String token, String next) throws Exception {
        return mvc.perform(patch(PATH + "/" + id + "/status").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("status", next))));
    }

    /** 현재 토큰으로 실제 병원 소속 검사를 호출한다. */
    private ResultActions scope(UUID id, String token) throws Exception {
        return mvc.perform(get("/api/v1/hospital/" + id + "/management-scope-check").header("Authorization", "Bearer " + token));
    }

    /** 승인·정지·해제의 전체 흐름과 재로그인 없이 바뀌는 권한·서버 처리 기록을 확인한다. */
    @Test void suspendsAndResumesExistingTokenWithoutChangingApproval() throws Exception {
        // 1. 실제 가입·승인을 마친 병원은 ACTIVE이고 기존 토큰으로 본인 병원에 접근한다.
        Account admin = account(Role.SYSTEM_ADMIN); String adminToken = login(admin.email());
        Membership member = membership(adminToken); JsonNode login = loginResult(member.email());
        String token = login.path("accessToken").asText();
        assertThat(login.path("hospitalStatus").asText()).isEqualTo("ACTIVE");
        assertThat(login.path("approvalStatus").asText()).isEqualTo("APPROVED");
        scope(member.hospitalId(), token).andExpect(status().isOk());
        var originalApproval = jdbc.queryForMap("select status,reviewed_at,reviewed_by,approved_hospital_id from barobom.hospital_signup_applications where id=?", member.applicationId().toString());
        // 2. 위조한 처리자·시각은 사용하지 않고 서버 관리자의 마지막 처리 기록만 저장한다.
        Instant before = Instant.now().minusSeconds(1);
        JsonNode suspended = body(mvc.perform(patch(PATH + "/" + member.hospitalId() + "/status").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("status", "SUSPENDED", "statusChangedBy", UUID.randomUUID(),
                        "statusChangedAt", "2000-01-01T00:00:00Z")))).andExpect(status().isOk()));
        assertThat(suspended.path("statusChangedBy").asText()).isEqualTo(admin.id().toString());
        assertThat(Instant.parse(suspended.path("statusChangedAt").asText())).isBetween(before, Instant.now().plusSeconds(1));
        scope(member.hospitalId(), token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("HOSPITAL_SUSPENDED"));
        // 3. 정지 중에도 상태 안내용 로그인·내 정보·본인 신청 조회가 가능하며 승인·소속은 유지한다.
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.hospitalStatus").value("SUSPENDED")).andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.hospitalId").value(member.hospitalId().toString()));
        mvc.perform(get("/api/v1/hospital-applications/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.hospitalId").value(member.hospitalId().toString()));
        JsonNode relogin = loginResult(member.email());
        assertThat(relogin.path("hospitalStatus").asText()).isEqualTo("SUSPENDED");
        scope(member.hospitalId(), relogin.path("accessToken").asText()).andExpect(status().isForbidden());
        // 같은 상태의 재요청은 다른 관리자여도 원래 기록을 덮어쓰지 않는다.
        assertThat(body(change(member.hospitalId(), login(account(Role.SYSTEM_ADMIN).email()), "SUSPENDED").andExpect(status().isOk()))).isEqualTo(suspended);
        // 4. 해제 후 같은 토큰으로 다시 본인 병원만 접근하며 승인 기록·운영 일정은 바뀌지 않는다.
        change(member.hospitalId(), adminToken, "ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        scope(member.hospitalId(), token).andExpect(status().isOk());
        scope(UUID.randomUUID(), token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(jdbc.queryForMap("select status,reviewed_at,reviewed_by,approved_hospital_id from barobom.hospital_signup_applications where id=?", member.applicationId().toString())).isEqualTo(originalApproval);
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_operating_hours where hospital_id=?", Integer.class, member.hospitalId().toString())).isEqualTo(7);
    }

    /** 오늘 예약 수는 Asia/Seoul 오늘 날짜의 취소 제외 건수이며 다른 날짜·다른 병원 예약은 세지 않고 없으면 0이다. */
    @Test void countsTodayReservationsExcludingCancelled() throws Exception {
        String token = login(account(Role.SYSTEM_ADMIN).email()), prefix = UUID.randomUUID().toString();
        Hospital busy = hospital(prefix + "가병원"), empty = hospital(prefix + "나병원");
        Account patient = account(Role.PATIENT);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        // 1. 오늘 확정 2건·오늘 취소 1건·어제와 내일 각 1건을 실제 예약 테이블에 준비한다.
        String insert = "insert into barobom.reservations (id,hospital_id,patient_account_id,reservation_date,start_time,end_time,status,"
                + "status_changed_by,status_changed_at,cancelled_by_role,created_at,updated_at) values (?,?,?,?,?,?,?,?,?,?,now(6),now(6))";
        Object[][] rows = {
            {today, "10:00", "10:30", "CONFIRMED"}, {today, "10:30", "11:00", "CONFIRMED"}, {today, "11:00", "11:30", "CANCELLED"},
            {today.minusDays(1), "10:00", "10:30", "CONFIRMED"}, {today.plusDays(1), "10:00", "10:30", "CONFIRMED"}};
        for (Object[] row : rows) {
            boolean cancelled = row[3].equals("CANCELLED");
            jdbc.update(insert, UUID.randomUUID().toString(), busy.getId().toString(), patient.id().toString(), row[0], row[1], row[2], row[3],
                    cancelled ? patient.id().toString() : null, cancelled ? java.sql.Timestamp.from(Instant.now()) : null, cancelled ? "PATIENT" : null);
        }
        // 2. 목록에서 예약이 있는 병원은 2, 없는 병원은 0이다.
        JsonNode items = body(mvc.perform(get(PATH).param("keyword", prefix).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())).path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("id").asText()).isEqualTo(busy.getId().toString());
        assertThat(items.get(0).path("todayReservationCount").asLong()).isEqualTo(2);
        assertThat(items.get(1).path("id").asText()).isEqualTo(empty.getId().toString());
        assertThat(items.get(1).path("todayReservationCount").asLong()).isZero();
        // 3. 새 상세 API도 목록과 같은 날짜·취소 제외 규칙으로 집계한다.
        mvc.perform(get(PATH + "/" + busy.getId()).header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.todayReservationCount").value(2));
        mvc.perform(get(PATH + "/" + empty.getId()).header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.todayReservationCount").value(0));
    }

    /** 상세는 가입 스냅샷 대신 현재 정보·요일 일정을 읽고 담당자 연락처는 마스킹한다. */
    @Test void showsCurrentHospitalDetailInsteadOfSignupSnapshot() throws Exception {
        Account admin = account(Role.SYSTEM_ADMIN); String token = login(admin.email());
        Membership member = membership(token);
        // 1. 승인 후 병원 정보·담당자·월요일 운영 시간을 바꾼다. 신청 당시 값은 그대로 둔다.
        jdbc.update("update barobom.hospitals set name=?,address=?,address_detail=?,phone_number=? where id=?",
                "현재 운영 병원", "현재 운영 주소", "현재 2층", "0211112222", member.hospitalId().toString());
        jdbc.update("update barobom.user_accounts set name=?,phone_number=? where email=?", "현재 담당자", "01012345678", member.email());
        jdbc.update("update barobom.hospital_operating_hours set open_time='10:00',close_time='19:00',break_start='13:00',break_end='14:00' "
                + "where hospital_id=? and day_of_week=1", member.hospitalId().toString());
        // 2. 목록의 병원 ID로 상세를 읽고 현재 값·7개 요일·승인 연결을 확인한다.
        JsonNode detail = body(mvc.perform(get(PATH + "/" + member.hospitalId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()));
        assertThat(detail.path("id").asText()).isEqualTo(member.hospitalId().toString());
        assertThat(detail.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(detail.path("hospital").path("name").asText()).isEqualTo("현재 운영 병원");
        assertThat(detail.path("hospital").path("address").asText()).isEqualTo("현재 운영 주소");
        assertThat(detail.path("hospital").path("addressDetail").asText()).isEqualTo("현재 2층");
        assertThat(detail.path("hospital").path("phoneNumber").asText()).isEqualTo("0211112222");
        assertThat(detail.path("hospital").path("businessRegistrationNumber").asText()).hasSize(10);
        assertThat(detail.path("hospital").path("latitude").asDouble()).isEqualTo(37.4765);
        assertThat(detail.path("manager").path("name").asText()).isEqualTo("현재 담당자");
        assertThat(detail.path("manager").path("email").asText()).isEqualTo(member.email());
        assertThat(detail.path("manager").path("maskedPhoneNumber").asText()).isEqualTo("010-****-5678");
        assertThat(detail.path("manager").has("phoneNumber")).isFalse();
        assertThat(detail.toString().contains("01012345678")).isFalse();
        assertThat(detail.findValues("passwordHash").isEmpty()).isTrue();
        assertThat(detail.findValues("agreements").isEmpty()).isTrue();
        assertThat(detail.path("operatingHours")).hasSize(7);
        for (int index = 0; index < 7; index++) assertThat(detail.path("operatingHours").get(index).path("dayOfWeek").asInt()).isEqualTo(index + 1);
        assertThat(detail.path("operatingHours").get(0).path("openTime").asText()).isEqualTo("10:00");
        assertThat(detail.path("operatingHours").get(0).path("breakStart").asText()).isEqualTo("13:00");
        assertThat(detail.path("operatingHours").get(6).path("closed").asBoolean()).isTrue();
        assertThat(detail.path("timezone").asText()).isEqualTo("Asia/Seoul");
        assertThat(detail.path("signupApplication").path("id").asText()).isEqualTo(member.applicationId().toString());
        assertThat(detail.path("signupApplication").path("approvedBy").asText()).isEqualTo(admin.id().toString());
        assertThat(detail.path("signupApplication").path("approvedAt").asText()).isNotBlank();
        // 3. 기존 가입 신청 상세의 병원 주소·운영 일정은 신청 당시 값을 유지한다.
        mvc.perform(get("/api/v1/admin/hospital-applications/" + member.applicationId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hospital.address").value("가상 기본 주소"))
                .andExpect(jsonPath("$.operatingHours[0].openTime").value("09:00"));
    }

    /** 정지된 병원도 관리자가 상세와 마지막 상태 변경 기록을 확인할 수 있다. */
    @Test void showsSuspendedHospitalDetailWithoutChangingApproval() throws Exception {
        Account admin = account(Role.SYSTEM_ADMIN); String token = login(admin.email());
        Membership member = membership(token);
        change(member.hospitalId(), token, "SUSPENDED").andExpect(status().isOk());
        mvc.perform(get(PATH + "/" + member.hospitalId()).header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.statusChangedBy").value(admin.id().toString()))
                .andExpect(jsonPath("$.signupApplication.id").value(member.applicationId().toString()));
        assertThat(jdbc.queryForObject("select status from barobom.hospital_signup_applications where id=?", String.class,
                member.applicationId().toString())).isEqualTo("APPROVED");
    }

    /** 가입 신청·좌표·운영 일정이 없는 기존 병원도 빈 연결 값으로 상세를 반환한다. */
    @Test void supportsHospitalWithoutSignupOrWeeklySchedule() throws Exception {
        Hospital hospital = hospital("가상 기존 병원"); String token = login(account(Role.SYSTEM_ADMIN).email());
        JsonNode detail = body(mvc.perform(get(PATH + "/" + hospital.getId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()));
        assertThat(detail.path("manager").isNull()).isTrue();
        assertThat(detail.path("signupApplication").isNull()).isTrue();
        assertThat(detail.path("hospital").path("latitude").isNull()).isTrue();
        assertThat(detail.path("operatingHours").isEmpty()).isTrue();
        assertThat(detail.path("todayReservationCount").asLong()).isZero();
    }

    /** 현재 소속이 해당 병원이 아닌 신청자 정보는 담당자로 표시하지 않는다. */
    @Test void omitsManagerWhenCurrentHospitalMembershipNoLongerMatches() throws Exception {
        String token = login(account(Role.SYSTEM_ADMIN).email()); Membership member = membership(token);
        Hospital other = hospital("가상 다른 병원");
        jdbc.update("update barobom.user_accounts set hospital_id=? where email=?", other.getId().toString(), member.email());
        JsonNode detail = body(mvc.perform(get(PATH + "/" + member.hospitalId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()));
        assertThat(detail.path("manager").isNull()).isTrue();
        assertThat(detail.path("signupApplication").path("id").asText()).isEqualTo(member.applicationId().toString());
    }

    /** Swagger는 상세 전용 모델과 마스킹 연락처를 문서화하고 오류 응답도 제공한다. */
    @Test void documentsHospitalDetailAndMaskedManager() throws Exception {
        JsonNode document = body(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        JsonNode operation = document.path("paths").path(PATH + "/{id}").path("get");
        assertThat(operation.path("summary").asText()).isEqualTo("관리자 병원 상세 조회");
        assertThat(operation.path("responses").has("400")).isTrue();
        assertThat(operation.path("responses").has("404")).isTrue();
        assertThat(operation.path("security").isEmpty()).isFalse();
        JsonNode schema = operation.path("responses").path("200").path("content").elements().next().path("schema");
        assertThat(schema.path("$ref").asText()).isEqualTo("#/components/schemas/ManagedHospitalDetail");
        JsonNode manager = document.path("components").path("schemas").path("ManagedHospitalManager").path("properties");
        assertThat(manager.has("maskedPhoneNumber")).isTrue();
        assertThat(manager.has("phoneNumber")).isFalse();
        assertThat(manager.has("passwordHash")).isFalse();
    }

    /** 부분 검색·공백 처리·안정적인 페이지 순서·전체 건수와 필요한 필드만 반환하는지 확인한다. */
    @Test void searchesAndPaginatesCurrentHospitalInformation() throws Exception {
        String token = login(account(Role.SYSTEM_ADMIN).email()), prefix = UUID.randomUUID().toString();
        hospital(prefix + "나병원"); hospital(prefix + "가병원"); Hospital third = hospital(prefix + "가병원");
        change(third.getId(), token, "SUSPENDED").andExpect(status().isOk());
        List<String> ids = jdbc.queryForList("select id from barobom.hospitals where name like ? order by name,id", String.class, prefix + "%");
        for (int page = 0; page < 3; page++) {
            JsonNode result = body(mvc.perform(get(PATH).param("keyword", " " + prefix + " ").param("page", "" + page).param("size", "1")
                    .header("Authorization", "Bearer " + token)).andExpect(status().isOk()));
            assertThat(result.path("totalElements").asInt()).isEqualTo(3);
            assertThat(result.path("totalPages").asInt()).isEqualTo(3);
            assertThat(result.path("hasNext").asBoolean()).isEqualTo(page < 2);
            JsonNode item = result.path("items").get(0);
            assertThat(item.path("id").asText()).isEqualTo(ids.get(page));
            // 예약이 없는 병원은 null이 아니라 0이다.
            assertThat(item.path("todayReservationCount").isIntegralNumber()).isTrue();
            assertThat(item.path("todayReservationCount").asLong()).isZero();
            assertThat(item.path("address").asText()).isEqualTo("가상 기본 주소");
            assertThat(item.path("addressDetail").asText()).isEqualTo("가상 3층");
            assertThat(item.path("phoneNumber").asText()).isEqualTo("02-000-0000");
            assertThat(item.has("businessRegistrationNumber") || item.has("email") || item.has("passwordHash")).isFalse();
        }
        mvc.perform(get(PATH).param("keyword", prefix).param("page", "3").param("size", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.totalElements").value(3));
        long total = hospitals.count();
        mvc.perform(get(PATH).param("keyword", "  ").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(total));
        // 승인 후 병원 정보가 바뀌면 신청 스냅샷 대신 실제 병원 정보를 검색한다.
        jdbc.update("update barobom.hospitals set name=? where id=?", prefix + "새병원", third.getId().toString());
        mvc.perform(get(PATH).param("keyword", prefix + "새병원").header("Authorization", "Bearer " + token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].status").value("SUSPENDED"));
    }

    /** %·_·역슬래시가 전체 검색이나 SQL 문법으로 해석되지 않는지 실제 MySQL에서 확인한다. */
    @ParameterizedTest @ValueSource(strings = {"%", "_", "\\", "' OR '1'='1"})
    void treatsSearchCharactersLiterally(String character) throws Exception {
        String keyword = UUID.randomUUID() + character; Hospital target = hospital(keyword + "병원");
        hospital(keyword.replace(character, "X") + "병원");
        mvc.perform(get(PATH).param("keyword", keyword).header("Authorization", "Bearer " + login(account(Role.SYSTEM_ADMIN).email())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].id").value(target.getId().toString()));
    }

    /** 잘못된 페이지·너무 긴 검색어는 DB 오류 대신 공통 400으로 안내한다. */
    @ParameterizedTest @CsvSource({"page,-1", "page,abc", "page,2147483647", "size,0", "size,51", "size,abc", "keyword,LONG"})
    void rejectsInvalidQuery(String key, String value) throws Exception {
        mvc.perform(get(PATH).param(key, value.equals("LONG") ? "가".repeat(101) : value)
                .header("Authorization", "Bearer " + login(account(Role.SYSTEM_ADMIN).email())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    /** 상태 누락·오타·승인 상태·깨진 JSON을 이용 상태 요청으로 받지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"{}", "{\"status\":null}", "{\"status\":\"PENDING\"}", "{\"status\":\"active\"}", "{\"status\":7}", "{\"status\":0}", "{\"status\":1}", "{broken"})
    void rejectsInvalidStatusBody(String input) throws Exception {
        Hospital hospital = hospital("가상 입력 검증 병원");
        mvc.perform(patch(PATH + "/" + hospital.getId() + "/status").header("Authorization", "Bearer " + login(account(Role.SYSTEM_ADMIN).email()))
                .contentType(MediaType.APPLICATION_JSON).content(input)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(hospitals.findById(hospital.getId()).orElseThrow().getStatus()).isEqualTo(HospitalStatus.ACTIVE);
    }

    /** 미로그인·환자·승인 전 병원·승인 후 병원 모두 관리자 관리 API에 접근하지 못한다. */
    @ParameterizedTest @ValueSource(strings = {"anonymous", "PATIENT", "pending", "approved", "suspended"})
    void restrictsAllManagementOperations(String role) throws Exception {
        String token = null; Hospital target = hospital("가상 권한 검증 병원");
        if (role.equals("PATIENT")) token = login(account(Role.PATIENT).email());
        if (role.equals("pending")) token = login(account(Role.HOSPITAL_ADMIN).email());
        if (role.equals("approved") || role.equals("suspended")) {
            String admin = login(account(Role.SYSTEM_ADMIN).email()); Membership member = membership(admin); token = login(member.email());
            if (role.equals("suspended")) change(member.hospitalId(), admin, "SUSPENDED").andExpect(status().isOk());
        }
        for (boolean patch : List.of(false, true)) {
            var request = patch ? patch(PATH + "/" + target.getId() + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SUSPENDED\"}") : get(PATH);
            if (token != null) request.header("Authorization", "Bearer " + token);
            mvc.perform(request).andExpect(token == null ? status().isUnauthorized() : status().isForbidden());
        }
        var detail = get(PATH + "/" + target.getId());
        if (token != null) detail.header("Authorization", "Bearer " + token);
        mvc.perform(detail).andExpect(token == null ? status().isUnauthorized() : status().isForbidden());
        assertThat(hospitals.findById(target.getId()).orElseThrow().getStatus()).isEqualTo(HospitalStatus.ACTIVE);
    }

    /** 없는 병원과 잘못된 UUID를 구분해 안내한다. */
    @Test void distinguishesMissingAndMalformedId() throws Exception {
        String token = login(account(Role.SYSTEM_ADMIN).email());
        change(UUID.randomUUID(), token, "SUSPENDED").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("HOSPITAL_NOT_FOUND"));
        mvc.perform(patch(PATH + "/invalid/status").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(get(PATH + "/" + UUID.randomUUID()).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("HOSPITAL_NOT_FOUND"));
        mvc.perform(get(PATH + "/invalid").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    /** 저장 오류가 나면 상태와 처리 기록 모두 롤백되고 같은 요청을 다시 처리할 수 있는지 확인한다. */
    @Test void rollsBackStatusAndMetadataOnWriteFailure() throws Exception {
        Hospital hospital = hospital("가상 롤백 병원"); String token = login(account(Role.SYSTEM_ADMIN).email());
        try {
            doThrow(new DataIntegrityViolationException("controlled write failure")).when(hospitals).saveAndFlush(any(Hospital.class));
            change(hospital.getId(), token, "SUSPENDED").andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
        } finally { reset(hospitals); }
        Hospital restored = hospitals.findById(hospital.getId()).orElseThrow();
        assertThat(restored.getStatus()).isEqualTo(HospitalStatus.ACTIVE);
        assertThat(restored.getStatusChangedAt()).isNull(); assertThat(restored.getStatusChangedBy()).isNull();
        change(hospital.getId(), token, "SUSPENDED").andExpect(status().isOk());
    }

    /** 관리자 역할이 바뀐 기존 토큰과 예전 프로필을 서비스에 전달해도 변경하지 못한다. */
    @Test void rejectsRevokedAdministratorWithStaleProfile() throws Exception {
        Hospital hospital = hospital("가상 관리자 검증 병원"); Account admin = account(Role.SYSTEM_ADMIN); String token = login(admin.email());
        var earlier = profiles.findBySubject(admin.id().toString()).orElseThrow();
        jdbc.update("update barobom.user_accounts set role='PATIENT' where id=?", admin.id().toString());
        change(hospital.getId(), token, "SUSPENDED").andExpect(status().isForbidden());
        assertThatThrownBy(() -> management.changeStatus(earlier, hospital.getId(), new HospitalManagementDtos.StatusChange(HospitalStatus.SUSPENDED)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("ACCESS_DENIED"));
        assertThat(hospitals.findById(hospital.getId()).orElseThrow().getStatus()).isEqualTo(HospitalStatus.ACTIVE);
    }

    /** 같은 상태의 경쟁 요청은 모두 같은 결과를 받고 정지·해제 경쟁도 일관된 최종 상태를 남긴다. */
    @ParameterizedTest @ValueSource(strings = {"SUSPENDED", "ACTIVE"})
    void serializesConcurrentStatusChanges(String second) throws Exception {
        Hospital hospital = hospital("가상 동시 변경 병원");
        String firstToken = login(account(Role.SYSTEM_ADMIN).email()), secondToken = login(account(Role.SYSTEM_ADMIN).email());
        var start = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<JsonNode> first = () -> { start.await(); return body(change(hospital.getId(), firstToken, "SUSPENDED").andExpect(status().isOk())); };
            Callable<JsonNode> other = () -> { start.await(); return body(change(hospital.getId(), secondToken, second).andExpect(status().isOk())); };
            var a = pool.submit(first); var b = pool.submit(other); start.countDown();
            JsonNode x = a.get(25, TimeUnit.SECONDS), y = b.get(25, TimeUnit.SECONDS);
            Hospital stored = hospitals.findById(hospital.getId()).orElseThrow();
            if (second.equals("SUSPENDED")) assertThat(x).isEqualTo(y);
            assertThat(stored.getStatus()).isIn(HospitalStatus.SUSPENDED, HospitalStatus.valueOf(second));
            JsonNode finalResult = stored.getStatus() == HospitalStatus.SUSPENDED ? x : y;
            assertThat(stored.getStatusChangedBy().toString()).isEqualTo(finalResult.path("statusChangedBy").asText());
            assertThat(stored.getStatusChangedAt()).isEqualTo(Instant.parse(finalResult.path("statusChangedAt").asText()));
        } finally { pool.shutdownNow(); }
    }

    /** DB에서도 잘못된 상태·기록 누락·없는 처리자 ID를 저장하지 못하게 한다. */
    @Test void enforcesDatabaseStatusConstraints() {
        Hospital hospital = hospital("가상 상태 제약 병원"); String id = hospital.getId().toString();
        assertDatabaseConstraint(() -> jdbc.update("update barobom.hospitals set status='PENDING' where id=?", id), 3819);
        assertDatabaseConstraint(() -> jdbc.update("update barobom.hospitals set status='SUSPENDED' where id=?", id), 3819);
        assertDatabaseConstraint(() -> jdbc.update("update barobom.hospitals set status_changed_at=current_timestamp(6) where id=?", id), 3819);
        assertDatabaseConstraint(() -> jdbc.update("update barobom.hospitals set status='SUSPENDED',status_changed_by=?,status_changed_at=current_timestamp(6) where id=?",
                UUID.randomUUID().toString(), id), 1452);
    }

    /** Spring 예외 분류와 무관하게 실제 MySQL CHECK(3819)·외래 키(1452) 오류를 확인한다. */
    private void assertDatabaseConstraint(Runnable action, int errorCode) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(org.springframework.dao.DataAccessException.class, failure -> {
            assertThat(failure.getMostSpecificCause()).isInstanceOf(java.sql.SQLException.class);
            assertThat(((java.sql.SQLException) failure.getMostSpecificCause()).getErrorCode()).isEqualTo(errorCode);
        });
    }

    /** Swagger의 실제 2개 경로·인증·입력 enum·예약 수 null 계약을 확인한다. */
    @Test void documentsManagementApiWithoutExposingAuthenticationObject() throws Exception {
        JsonNode document = body(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        for (String path : List.of(PATH, PATH + "/{id}/status")) {
            JsonNode operation = document.path("paths").path(path).path(path.equals(PATH) ? "get" : "patch");
            for (String response : List.of("200", "400", "401", "403", "503")) assertThat(operation.path("responses").has(response)).isTrue();
            assertThat(operation.path("security").get(0).has("bearerAuth")).isTrue();
            for (JsonNode parameter : operation.path("parameters")) assertThat(parameter.path("name").asText()).isNotEqualTo("authentication");
        }
        var schemas = document.path("components").path("schemas");
        assertThat(schemas.path("ManagedHospital").path("properties").path("todayReservationCount").path("type").toString())
                .contains("integer").doesNotContain("null");
        assertThat(schemas.path("StatusChange").path("properties").path("status").path("enum").toString()).contains("ACTIVE", "SUSPENDED");
        assertThat(schemas.path("Account").path("properties").has("hospitalStatus")).isTrue();
        assertThat(schemas.path("Token").path("properties").has("hospitalStatus")).isTrue();
    }

    /** 운영에 없는 테스트 경로에 실제 병원 소속 검사를 연결한다. */
    @TestConfiguration static class ScopeConfiguration {
        /** 테스트용 컨트롤러를 등록한다. */
        @Bean ManagementScopeController managementScopeController(HospitalAccess access) { return new ManagementScopeController(access); }
    }
    /** 테스트 전용이며 Swagger와 운영 컨트롤러에서 제외한다. */
    @RestController @Hidden static class ManagementScopeController {
        private final HospitalAccess access;
        /** 실제 병원 소속 검사 기능을 받는다. */
        ManagementScopeController(HospitalAccess access) { this.access = access; }
        /** 현재 이용 가능한 본인 병원만 접근하는지 확인한다. */
        @GetMapping("/api/v1/hospital/{hospitalId}/management-scope-check")
        Map<String, Boolean> scope(AccountAuthenticationToken authentication, @PathVariable UUID hospitalId) {
            access.requireOwnHospital(authentication, hospitalId); return Map.of("allowed", true);
        }
    }
}
