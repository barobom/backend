package com.barobom.backend;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.*;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 실제 MySQL·가입·승인·예약 API로 병원의 하루 목록·요약·초진, 내원·진료 완료·미내원 전이, 월간 달력과 병원 간 분리를 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class HospitalReservationIntegrationTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicLong BUSINESS = new AtomicLong(8500000000L);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired PasswordEncoder passwords;

    /** 승인된 병원과 담당자 토큰이다. */
    private record Clinic(UUID id, String adminToken) { }

    /** 테스트 DB에만 역할을 준비하고 로그인 토큰을 반환한다. */
    private String accountToken(Role role, String name) throws Exception {
        var value = accounts.saveAndFlush(UserAccount.patient(UUID.randomUUID() + "@example.invalid", passwords.encode(PASSWORD),
                name, "01012345678", "v1", "v1", Instant.now()));
        if (role != Role.PATIENT) jdbc.update("update barobom.user_accounts set role=? where id=?", role.name(), value.getId().toString());
        return login(value.getEmail());
    }

    /** 실제 로그인 토큰을 메모리에서만 사용한다. */
    private String login(String email) throws Exception {
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD)))).andExpect(status().isOk())).path("accessToken").asText();
    }

    /** 응답 JSON을 읽되 실패 시 전체 요청·응답을 출력하지 않는다. */
    private JsonNode body(ResultActions result) throws Exception { return json.readTree(result.andReturn().getResponse().getContentAsByteArray()); }

    /** 가입·승인으로 매일 09:00–18:00(점심 13:00–14:00) 병원을 만든다. */
    private Clinic clinic() throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        var hours = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) hours.add(Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:00",
                "breakStart", "13:00", "breakEnd", "14:00"));
        var input = Map.of("account", Map.of("email", email, "password", PASSWORD, "name", "가상 담당자", "phoneNumber", "01000000000",
                "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1")),
                "hospital", Map.of("name", "가상 관리 병원", "departmentCode", "INTERNAL_MEDICINE", "latitude", 37.4765, "longitude", 126.9816, "businessRegistrationNumber", Long.toString(BUSINESS.incrementAndGet()),
                        "address", "가상 기본 주소", "phoneNumber", "02-000-0000"),
                "hospitalInfoAgreement", Map.of("agreed", true, "version", "v1"), "operatingHours", hours);
        JsonNode application = body(mvc.perform(post("/api/v1/hospital-applications").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(input))).andExpect(status().isCreated()));
        JsonNode approved = body(mvc.perform(post("/api/v1/admin/hospital-applications/" + application.path("id").asText() + "/approve")
                .header("Authorization", "Bearer " + accountToken(Role.SYSTEM_ADMIN, "가상 관리자"))).andExpect(status().isOk()));
        return new Clinic(UUID.fromString(approved.path("approvedHospitalId").asText()), login(email));
    }

    /** Asia/Seoul 날짜·시각을 +09:00 ISO 문자열로 만든다. */
    private String at(LocalDate date, String time) {
        return date.atTime(LocalTime.parse(time)).atZone(SEOUL).toOffsetDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX"));
    }

    /** 인증 헤더와 JSON 본문을 붙인 요청을 수행한다. */
    private ResultActions send(MockHttpServletRequestBuilder request, String token, Object input) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (input != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input));
        return mvc.perform(request);
    }

    /** 환자가 예약하고 예약 ID를 반환한다. */
    private String reserve(String patient, UUID hospitalId, LocalDate date, String time) throws Exception {
        return body(send(post("/api/v1/patient/reservations").header("Idempotency-Key", UUID.randomUUID().toString()), patient,
                Map.of("hospitalId", hospitalId, "startsAt", at(date, time))).andExpect(status().isCreated())).path("reservationId").asText();
    }

    /** 병원의 하루 목록을 조회한다. */
    private JsonNode day(Clinic clinic, LocalDate date, String status) throws Exception {
        var request = get("/api/v1/hospital/reservations").param("date", date.toString());
        if (status != null) request.param("status", status);
        return body(send(request, clinic.adminToken(), null).andExpect(status().isOk()));
    }

    /** 상태 변경 요청을 보낸다. */
    private ResultActions change(Clinic clinic, String id, String status, long version, String memo) throws Exception {
        var input = new HashMap<String, Object>(Map.of("status", status, "expectedVersion", version));
        if (memo != null) input.put("memo", memo);
        return send(patch("/api/v1/hospital/reservations/" + id + "/status"), clinic.adminToken(), input);
    }

    /** 병원 기준 오늘이다. */
    private LocalDate today() { return LocalDate.now(SEOUL); }

    /** 하루 목록은 시간순이고 요약은 필터와 무관하다. 연락처는 마스킹하고 다른 병원에는 보이지 않는다. */
    @Test void listsDayWithSummaryAndMaskedContacts() throws Exception {
        Clinic clinic = clinic(), other = clinic(); LocalDate date = today().plusDays(2);
        String first = accountToken(Role.PATIENT, "가상 환자1"), second = accountToken(Role.PATIENT, "가상 환자2"), third = accountToken(Role.PATIENT, "가상 환자3");
        reserve(first, clinic.id(), date, "10:00");
        String cancelled = reserve(second, clinic.id(), date, "10:30");
        String moved = reserve(third, clinic.id(), date, "11:00");
        send(post("/api/v1/patient/reservations/" + cancelled + "/cancel"), second, Map.of("expectedVersion", 1)).andExpect(status().isOk());
        send(patch("/api/v1/patient/reservations/" + moved + "/schedule"), third, Map.of("startsAt", at(date, "11:30"), "expectedVersion", 1)).andExpect(status().isOk());
        // 1. 시간순 목록과 상단 요약(취소 아닌 2, 변경 1, 취소 1).
        JsonNode all = day(clinic, date, null);
        assertThat(all.path("summary").path("total").asLong()).isEqualTo(2);
        assertThat(all.path("summary").path("rescheduled").asLong()).isEqualTo(1);
        assertThat(all.path("summary").path("cancelled").asLong()).isEqualTo(1);
        assertThat(all.path("items")).extracting(item -> item.path("startTime").asText()).containsExactly("10:00", "10:30", "11:30");
        JsonNode item = all.path("items").get(2);
        assertThat(item.path("previousStartTime").asText()).isEqualTo("11:00");
        assertThat(item.path("patientName").asText()).isEqualTo("가상 환자3");
        assertThat(item.path("maskedPhoneNumber").asText()).isEqualTo("010-****-5678");
        assertThat(item.path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(item.path("isFirstVisit").asBoolean()).isTrue();
        assertThat(item.has("phoneNumber") || item.has("email")).isFalse();
        // 2. 상태 필터는 목록만 거르고 요약은 그대로다.
        JsonNode onlyCancelled = day(clinic, date, "CANCELLED");
        assertThat(onlyCancelled.path("items")).hasSize(1);
        assertThat(onlyCancelled.path("summary")).isEqualTo(all.path("summary"));
        send(get("/api/v1/hospital/reservations").param("date", date.toString()).param("status", "UNKNOWN"), clinic.adminToken(), null)
                .andExpect(status().isBadRequest());
        send(get("/api/v1/hospital/reservations"), clinic.adminToken(), null).andExpect(status().isBadRequest());
        // 3. 다른 병원에는 보이지 않는다.
        JsonNode foreign = day(other, date, null);
        assertThat(foreign.path("items")).isEmpty();
        assertThat(foreign.path("summary").path("total").asLong()).isZero();
    }

    /** 내원 → 진료 완료(메모 필수) 흐름, 같은 상태 재요청, 허용되지 않은 전이·버전 충돌, 메모 노출 범위와 초진 판정을 확인한다. */
    @Test void movesThroughVisitAndCompletion() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(3);
        String id = reserve(patient, clinic.id(), date, "09:00");
        // 1. 확정에서 바로 완료나 아직 시각 전 미내원은 409, 버전 불일치도 409다.
        change(clinic, id, "COMPLETED", 1, "메모").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        change(clinic, id, "NO_SHOW", 1, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        change(clinic, id, "CONFIRMED", 1, null).andExpect(status().isConflict());
        change(clinic, id, "CHECKED_IN", 3, null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        change(clinic, id, "CHECKED_IN", 1, "내원 메모").andExpect(status().isBadRequest());
        // 2. 내원 처리 후 같은 요청은 기존 기록 그대로 200이다. 환자는 더 이상 취소할 수 없다.
        JsonNode visited = body(change(clinic, id, "CHECKED_IN", 1, null).andExpect(status().isOk()));
        assertThat(visited.path("status").asText()).isEqualTo("CHECKED_IN");
        assertThat(visited.path("version").asLong()).isEqualTo(2);
        var record = jdbc.queryForMap("select status_changed_by,status_changed_at from barobom.reservations where id=?", id);
        change(clinic, id, "CHECKED_IN", 1, null).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        assertThat(jdbc.queryForMap("select status_changed_by,status_changed_at from barobom.reservations where id=?", id)).isEqualTo(record);
        send(post("/api/v1/patient/reservations/" + id + "/cancel"), patient, Map.of("expectedVersion", 2)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        // 3. 진료 완료는 메모가 필수다. 메모는 병원 목록에만 보이고 환자 응답에는 없다.
        change(clinic, id, "COMPLETED", 2, "   ").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        change(clinic, id, "COMPLETED", 2, "  가상 진료 메모  ").andExpect(status().isOk()).andExpect(jsonPath("$.memo").value("가상 진료 메모"));
        assertThat(day(clinic, date, null).path("items").get(0).path("memo").asText()).isEqualTo("가상 진료 메모");
        JsonNode patientView = body(send(get("/api/v1/patient/reservations/" + id), patient, null).andExpect(status().isOk()));
        assertThat(patientView.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(patientView.has("memo")).isFalse();
        // 4. 진료 완료 이후의 같은 병원 예약은 재진이다. 완료된 예약 자신은 초진으로 남는다.
        String later = reserve(patient, clinic.id(), date.plusDays(1), "09:00");
        JsonNode next = day(clinic, date.plusDays(1), null).path("items").get(0);
        assertThat(next.path("reservationId").asText()).isEqualTo(later);
        assertThat(next.path("isFirstVisit").asBoolean()).isFalse();
        assertThat(day(clinic, date, null).path("items").get(0).path("isFirstVisit").asBoolean()).isTrue();
    }

    /** 진료 시각이 지난 확정 예약만 미내원 처리할 수 있다. 다른 병원 예약은 404이고 바뀌지 않는다. */
    @Test void marksNoShowOnlyAfterStartAndIsolatesHospitals() throws Exception {
        Clinic clinic = clinic(), other = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(4);
        String id = reserve(patient, clinic.id(), date, "15:00");
        change(other, id, "CHECKED_IN", 1, null).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
        change(clinic, UUID.randomUUID().toString(), "CHECKED_IN", 1, null).andExpect(status().isNotFound());
        // 테스트에서만 진료 날짜를 어제로 옮겨 진료 시각이 지난 예약을 만든다.
        jdbc.update("update barobom.reservations set reservation_date=? where id=?", today().minusDays(1), id);
        change(clinic, id, "NO_SHOW", 1, null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NO_SHOW"));
        change(clinic, id, "CHECKED_IN", 2, null).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select status from barobom.reservations where id=?", String.class, id)).isEqualTo("NO_SHOW");
    }

    /** 달력은 월의 모든 날짜에 취소 제외 건수·취소 건수·휴무를 넣는다. */
    @Test void buildsMonthlyCalendar() throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(5); YearMonth month = YearMonth.from(date);
        String a = accountToken(Role.PATIENT, "가상 환자1"), b = accountToken(Role.PATIENT, "가상 환자2");
        reserve(a, clinic.id(), date, "09:00");
        String cancelled = reserve(b, clinic.id(), date, "09:30");
        send(post("/api/v1/patient/reservations/" + cancelled + "/cancel"), b, Map.of("expectedVersion", 1)).andExpect(status().isOk());
        reserve(b, clinic.id(), date, "10:00");
        LocalDate closure = date.equals(month.atEndOfMonth()) ? date.minusDays(1) : date.plusDays(1);
        if (closure.isBefore(today())) closure = date.plusDays(1);
        send(post("/api/v1/hospital/closures"), clinic.adminToken(), Map.of("date", closure.toString())).andExpect(status().isCreated());
        JsonNode calendar = body(send(get("/api/v1/hospital/calendar").param("month", month.toString()), clinic.adminToken(), null).andExpect(status().isOk()));
        assertThat(calendar.path("month").asText()).isEqualTo(month.toString());
        assertThat(calendar.path("days")).hasSize(month.lengthOfMonth());
        JsonNode target = calendar.path("days").get(date.getDayOfMonth() - 1);
        assertThat(target.path("date").asText()).isEqualTo(date.toString());
        assertThat(target.path("reservationCount").asLong()).isEqualTo(2);
        assertThat(target.path("cancelledCount").asLong()).isEqualTo(1);
        assertThat(target.path("closed").asBoolean()).isFalse();
        if (YearMonth.from(closure).equals(month)) assertThat(calendar.path("days").get(closure.getDayOfMonth() - 1).path("closed").asBoolean()).isTrue();
        for (String invalid : List.of("2026-13", "2026-1", "202611", "abc")) {
            send(get("/api/v1/hospital/calendar").param("month", invalid), clinic.adminToken(), null).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
    }

    /** 환자·관리자는 병원 예약 관리 경로를 쓰지 못한다. */
    @Test void restrictsToHospitalAdmins() throws Exception {
        for (Role role : List.of(Role.PATIENT, Role.SYSTEM_ADMIN)) {
            String token = accountToken(role, "가상 사용자");
            send(get("/api/v1/hospital/reservations").param("date", today().toString()), token, null).andExpect(status().isForbidden());
            send(get("/api/v1/hospital/calendar").param("month", YearMonth.now(SEOUL).toString()), token, null).andExpect(status().isForbidden());
            send(patch("/api/v1/hospital/reservations/" + UUID.randomUUID() + "/status"), token, Map.of("status", "CHECKED_IN", "expectedVersion", 1))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/hospital/calendar").param("month", "2026-11")).andExpect(status().isUnauthorized());
    }
}
