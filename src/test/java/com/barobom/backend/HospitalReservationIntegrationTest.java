package com.barobom.backend;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.*;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.reservation.*;
import com.barobom.backend.security.*;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 실제 MySQL·가입·승인·예약 API로 병원 예약 조회·일정 변경·취소·진료 상태와 소속 분리·동시 처리·롤백을 검증한다. */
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
    @Autowired HospitalReservationService hospitalReservations;
    @Autowired JwtDecoder decoder;
    @Autowired AccountJwtAuthenticationConverter converter;
    // DB 중복 제약·저장 실패 사례에서만 제어하고 나머지는 실제 저장소와 칸 계산을 사용한다.
    @MockitoSpyBean ReservationRepository reservations;
    @MockitoSpyBean ReservationSlots slots;

    /** 승인된 병원과 담당자 식별자·로그인 토큰이다. */
    private record Clinic(UUID id, String adminToken, UUID accountId) { }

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
        return new Clinic(UUID.fromString(approved.path("approvedHospitalId").asText()), login(email), UUID.fromString(application.path("applicant").path("id").asText()));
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

    /** 두 병원 관리 API의 요청 경로를 만든다. */
    private MockHttpServletRequestBuilder mutationRequest(String id, String operation) {
        String path = "/api/v1/hospital/reservations/" + id + "/" + operation;
        return operation.equals("schedule") ? patch(path) : post(path);
    }

    /** 일정 변경·취소의 정상 요청 본문을 만든다. */
    private Map<String, Object> mutationInput(String operation, LocalDate date, long version) {
        return operation.equals("schedule") ? Map.of("startsAt", at(date, "10:30"), "expectedVersion", version) : Map.of("expectedVersion", version);
    }

    /** 병원 담당자로 일정 변경·취소 요청을 보낸다. */
    private ResultActions mutate(Clinic clinic, String id, String operation, Object input) throws Exception {
        return send(mutationRequest(id, operation), clinic.adminToken(), input);
    }

    /** 예약의 변경 가능 컬럼과 식별자를 비교한다. 요청 키·해시는 읽거나 출력하지 않는다. */
    private Map<String, Object> reservationRow(String id) {
        return jdbc.queryForMap("select id,hospital_id,patient_account_id,reservation_date,start_time,end_time,symptom,status,"
                + "status_changed_by,status_changed_at,previous_date,previous_start_time,rescheduled_by,rescheduled_at,cancel_reason,"
                + "memo,memo_written_by,memo_written_at,version,active_slot,created_at,updated_at from barobom.reservations where id=?", id);
    }

    /** 화면에 전달하는 1부터 시작하는 예약 버전을 읽는다. */
    private long version(String id) { return jdbc.queryForObject("select version+1 from barobom.reservations where id=?", Long.class, id); }

    /** 두 실제 API 요청을 같은 시작점에서 실행하고 응답과 HTTP 상태만 메모리에 모은다. */
    private List<JsonNode> competing(Callable<ResultActions> first, Callable<ResultActions> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2); CountDownLatch start = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<JsonNode>>();
            for (Callable<ResultActions> action : List.of(first, second)) futures.add(pool.submit(() -> {
                start.await();
                var response = action.call().andReturn().getResponse();
                var value = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(response.getContentAsByteArray());
                value.put("httpStatus", response.getStatus()); return value;
            }));
            start.countDown();
            return List.of(futures.get(0).get(30, TimeUnit.SECONDS), futures.get(1).get(30, TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }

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

    /** 병원의 일정 변경이 날짜·오프셋·직전 일정·담당자를 기록하고 환자·하루 목록·달력에도 반영되는지 확인한다. */
    @Test void hospitalReschedulesAndPreservesReservationOwner() throws Exception {
        // 1. 환자 예약과 원래 행을 준비하고 다른 오프셋의 새 시각을 보낸다.
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자");
        LocalDate originalDate = today().plusDays(2), nextDate = today().plusDays(3);
        String id = reserve(patient, clinic.id(), originalDate, "10:00");
        Map<String, Object> before = reservationRow(id);
        String offsetTime = OffsetDateTime.parse(at(nextDate, "10:30")).withOffsetSameInstant(ZoneOffset.ofHours(-5)).toString();
        JsonNode moved = body(mutate(clinic, id, "schedule", Map.of("startsAt", offsetTime, "expectedVersion", 1,
                "hospitalId", UUID.randomUUID(), "patientId", UUID.randomUUID(), "rescheduledBy", UUID.randomUUID(), "status", "COMPLETED"))
                .andExpect(status().isOk()));
        // 2. 응답·DB의 변경 결과와 보존할 정보를 확인한다. 본문의 병원·환자·처리자 입력은 사용하지 않는다.
        assertThat(moved.path("reservationId").asText()).isEqualTo(id);
        assertThat(moved.path("date").asText()).isEqualTo(nextDate.toString());
        assertThat(moved.path("startTime").asText()).isEqualTo("10:30");
        assertThat(moved.path("endTime").asText()).isEqualTo("11:00");
        assertThat(moved.path("previousDate").asText()).isEqualTo(originalDate.toString());
        assertThat(moved.path("previousStartTime").asText()).isEqualTo("10:00");
        assertThat(moved.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(moved.path("version").asLong()).isEqualTo(2);
        assertThat(moved.path("maskedPhoneNumber").asText()).isEqualTo("010-****-5678");
        assertThat(moved.has("phoneNumber") || moved.has("email")).isFalse();
        Map<String, Object> after = reservationRow(id);
        assertThat(after.get("rescheduled_by")).isEqualTo(clinic.accountId().toString());
        assertThat(after.get("rescheduled_at")).isNotNull();
        for (String key : List.of("reservation_date", "start_time", "end_time", "previous_date", "previous_start_time", "rescheduled_by", "rescheduled_at", "version", "updated_at")) {
            before.remove(key); after.remove(key);
        }
        assertThat(after).isEqualTo(before);
        // 3. 환자 조회·병원 목록·달력에서 같은 결과를 확인한 뒤 원래 칸을 다시 예약한다.
        send(get("/api/v1/patient/reservations/" + id), patient, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.startsAt").value(at(nextDate, "10:30"))).andExpect(jsonPath("$.previousStartsAt").value(at(originalDate, "10:00")))
                .andExpect(jsonPath("$.version").value(2)).andExpect(jsonPath("$.memo").doesNotExist());
        assertThat(day(clinic, originalDate, null).path("items")).isEmpty();
        assertThat(day(clinic, nextDate, null).path("summary").path("rescheduled").asLong()).isEqualTo(1);
        JsonNode calendar = body(send(get("/api/v1/hospital/calendar").param("month", YearMonth.from(nextDate).toString()), clinic.adminToken(), null).andExpect(status().isOk()));
        assertThat(calendar.path("days").get(nextDate.getDayOfMonth() - 1).path("reservationCount").asLong()).isEqualTo(1);
        reserve(patient, clinic.id(), originalDate, "10:00");
    }

    /** 병원 취소가 실제 담당자·사유를 남기고 중복 취소와 환자 재요청은 최초 기록을 보존한다. */
    @Test void hospitalCancelsIdempotentlyAndFreesSlot() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(2);
        String id = reserve(patient, clinic.id(), date, "10:00"); Map<String, Object> before = reservationRow(id);
        JsonNode cancelled = body(mutate(clinic, id, "cancel", Map.of("expectedVersion", 1, "reason", " 병원 일정 조정 ",
                "statusChangedBy", UUID.randomUUID(), "patientId", UUID.randomUUID(), "memo", "반영하지 않을 메모")).andExpect(status().isOk()));
        assertThat(cancelled.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.path("cancelReason").asText()).isEqualTo("병원 일정 조정");
        assertThat(cancelled.path("version").asLong()).isEqualTo(2);
        Map<String, Object> stored = reservationRow(id);
        assertThat(stored.get("status_changed_by")).isEqualTo(clinic.accountId().toString());
        assertThat(stored.get("status_changed_at")).isNotNull();
        Map<String, Object> unchanged = new HashMap<>(stored);
        for (String key : List.of("status", "status_changed_by", "status_changed_at", "cancel_reason", "version", "active_slot", "updated_at")) {
            before.remove(key); unchanged.remove(key);
        }
        assertThat(unchanged).isEqualTo(before);
        // 취소 재요청은 사유와 버전이 달라도 처음 취소 기록을 유지한다.
        mutate(clinic, id, "cancel", Map.of("expectedVersion", 1, "reason", "다른 사유")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        send(post("/api/v1/patient/reservations/" + id + "/cancel"), patient, Map.of("expectedVersion", 1)).andExpect(status().isOk());
        assertThat(reservationRow(id)).isEqualTo(stored);
        send(get("/api/v1/patient/reservations/" + id), patient, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelReason").value("병원 일정 조정")).andExpect(jsonPath("$.memo").doesNotExist());
        assertThat(day(clinic, date, null).path("summary").path("cancelled").asLong()).isEqualTo(1);
        JsonNode calendar = body(send(get("/api/v1/hospital/calendar").param("month", YearMonth.from(date).toString()), clinic.adminToken(), null).andExpect(status().isOk()));
        assertThat(calendar.path("days").get(date.getDayOfMonth() - 1).path("reservationCount").asLong()).isZero();
        assertThat(calendar.path("days").get(date.getDayOfMonth() - 1).path("cancelledCount").asLong()).isEqualTo(1);
        reserve(patient, clinic.id(), date, "10:00");
    }

    /** 다른 병원·없는 예약은 같은 404이고 잘못된 UUID는 400이며 원래 예약은 유지한다. */
    @ParameterizedTest @ValueSource(strings = {"schedule", "cancel"})
    void isolatesHospitalMutationsAndValidatesId(String operation) throws Exception {
        Clinic clinic = clinic(), other = clinic(); LocalDate date = today().plusDays(2);
        String id = reserve(accountToken(Role.PATIENT, "가상 환자"), clinic.id(), date, "10:00"); Map<String, Object> before = reservationRow(id);
        mutate(other, id, operation, mutationInput(operation, date, 1)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
        mutate(clinic, UUID.randomUUID().toString(), operation, mutationInput(operation, date, 1)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
        mutate(clinic, "invalid-id", operation, mutationInput(operation, date, 1)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(reservationRow(id)).isEqualTo(before);
        // 이미 취소된 다른 병원 예약도 중복 취소 결과를 공개하지 않는다.
        if (operation.equals("cancel")) {
            mutate(clinic, id, operation, mutationInput(operation, date, 1)).andExpect(status().isOk());
            mutate(other, id, operation, mutationInput(operation, date, 1)).andExpect(status().isNotFound());
        }
    }

    /** 미로그인·환자·플랫폼 관리자·미승인·이용 정지 병원은 두 쓰기 API를 사용할 수 없다. */
    @ParameterizedTest @ValueSource(strings = {"anonymous", "PATIENT", "SYSTEM_ADMIN", "unapproved", "suspended"})
    void restrictsHospitalMutations(String caller) throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(2);
        String id = reserve(patient, clinic.id(), date, "10:00"); Map<String, Object> before = reservationRow(id);
        String token = switch (caller) {
            case "anonymous" -> null; case "PATIENT" -> patient;
            case "unapproved" -> accountToken(Role.HOSPITAL_ADMIN, "가상 미승인 담당자");
            case "suspended" -> clinic.adminToken();
            default -> accountToken(Role.SYSTEM_ADMIN, "가상 관리자");
        };
        if (caller.equals("suspended")) send(patch("/api/v1/admin/hospitals/" + clinic.id() + "/status"), accountToken(Role.SYSTEM_ADMIN, "가상 관리자"), Map.of("status", "SUSPENDED")).andExpect(status().isOk());
        for (String operation : List.of("schedule", "cancel")) {
            var request = mutationRequest(id, operation).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(mutationInput(operation, date, 1)));
            if (token != null) request.header("Authorization", "Bearer " + token);
            mvc.perform(request).andExpect(token == null ? status().isUnauthorized() : status().isForbidden());
        }
        assertThat(reservationRow(id)).isEqualTo(before);
    }

    /** 요청 전 인증 정보가 남아 있어도 병원 잠금 시점에 이용 정지 상태를 다시 검사한다. */
    @Test void rechecksSuspensionAfterAuthentication() throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2);
        String id = reserve(accountToken(Role.PATIENT, "가상 환자"), clinic.id(), date, "10:00");
        var earlier = (AccountAuthenticationToken) converter.convert(decoder.decode(clinic.adminToken()));
        send(patch("/api/v1/admin/hospitals/" + clinic.id() + "/status"), accountToken(Role.SYSTEM_ADMIN, "가상 관리자"), Map.of("status", "SUSPENDED")).andExpect(status().isOk());
        Map<String, Object> before = reservationRow(id);
        assertThatThrownBy(() -> hospitalReservations.cancel(earlier, UUID.fromString(id), new ReservationDtos.Cancel(1L, null)))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.code()).isEqualTo("HOSPITAL_SUSPENDED"));
        assertThat(reservationRow(id)).isEqualTo(before);
    }

    /** 누락·null·0 이하 버전·잘못된 날짜·긴 사유는 공통 400이며 예약을 변경하지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"schedule", "cancel"})
    void rejectsMalformedHospitalMutationInputs(String operation) throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2);
        String id = reserve(accountToken(Role.PATIENT, "가상 환자"), clinic.id(), date, "10:00"); Map<String, Object> before = reservationRow(id);
        mvc.perform(mutationRequest(id, operation).header("Authorization", "Bearer " + clinic.adminToken())).andExpect(status().isBadRequest());
        for (Object version : Arrays.asList(null, 0, -1, "invalid")) {
            var input = new HashMap<>(mutationInput(operation, date, 1)); input.put("expectedVersion", version);
            mutate(clinic, id, operation, input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        var missingVersion = new HashMap<>(mutationInput(operation, date, 1)); missingVersion.remove("expectedVersion");
        mutate(clinic, id, operation, missingVersion).andExpect(status().isBadRequest());
        if (operation.equals("schedule")) {
            mutate(clinic, id, operation, Map.of("expectedVersion", 1)).andExpect(status().isBadRequest());
            mutate(clinic, id, operation, Map.of("expectedVersion", 1, "startsAt", "2026-11-19T10:30:00")).andExpect(status().isBadRequest());
        } else mutate(clinic, id, operation, Map.of("expectedVersion", 1, "reason", "가".repeat(201))).andExpect(status().isBadRequest());
        assertThat(reservationRow(id)).isEqualTo(before);
    }

    /** 점심·진료 밖·칸 경계·지난 날짜·기간 밖·같은 시간·이미 찬 칸은 거절하고 원래 예약을 보존한다. */
    @Test void rejectsUnavailableHospitalScheduleTargets() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(2);
        String id = reserve(patient, clinic.id(), date, "10:00"); reserve(patient, clinic.id(), date, "11:00");
        Map<String, Object> before = reservationRow(id);
        for (String target : List.of(at(date, "13:00"), at(date, "08:30"), at(date, "18:00"), at(date, "10:15"), at(date, "10:30:01"),
                date.atTime(10, 30, 0, 1_000_000).atZone(SEOUL).toOffsetDateTime().toString(), at(today().minusDays(1), "10:30"), at(today().plusDays(14), "10:30"))) {
            mutate(clinic, id, "schedule", Map.of("expectedVersion", 1, "startsAt", target)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RESERVATION_SLOT_UNAVAILABLE"));
        }
        mutate(clinic, id, "schedule", Map.of("expectedVersion", 1, "startsAt", at(date, "10:00"))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mutate(clinic, id, "schedule", Map.of("expectedVersion", 1, "startsAt", at(date, "11:00"))).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLOT_NOT_AVAILABLE"));
        assertThat(reservationRow(id)).isEqualTo(before);
    }

    /** 정기 휴무·임시 휴무로 지정한 다른 날짜로는 예약을 옮기지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"weekly", "temporary"})
    void rejectsReschedulingToHospitalClosure(String closure) throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2), target = date.plusDays(1);
        String id = reserve(accountToken(Role.PATIENT, "가상 환자"), clinic.id(), date, "10:00");
        if (closure.equals("temporary")) send(post("/api/v1/hospital/closures"), clinic.adminToken(), Map.of("date", target.toString())).andExpect(status().isCreated());
        else {
            var weekly = new ArrayList<Map<String, Object>>();
            for (int day = 1; day <= 7; day++) weekly.add(day == target.getDayOfWeek().getValue() ? Map.of("dayOfWeek", day, "closed", true)
                    : Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:00"));
            send(put("/api/v1/hospital/schedule"), clinic.adminToken(), Map.of("weekly", weekly)).andExpect(status().isOk());
        }
        Map<String, Object> before = reservationRow(id);
        mutate(clinic, id, "schedule", mutationInput("schedule", target, 1)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RESERVATION_SLOT_UNAVAILABLE"));
        assertThat(reservationRow(id)).isEqualTo(before);
    }

    /** 오래된 화면 버전으로는 두 병원 관리 API 모두 예약을 덮어쓰지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"schedule", "cancel"})
    void rejectsStaleHospitalMutationVersion(String operation) throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2);
        String id = reserve(accountToken(Role.PATIENT, "가상 환자"), clinic.id(), date, "10:00"); Map<String, Object> before = reservationRow(id);
        mutate(clinic, id, operation, mutationInput(operation, date, 2)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        assertThat(reservationRow(id)).isEqualTo(before);
    }

    /** 내원·완료·미내원·취소 또는 이미 시작한 예약은 허용된 취소 재요청 외에 변경하지 않는다. */
    @ParameterizedTest @CsvSource({"schedule,CHECKED_IN", "schedule,COMPLETED", "schedule,NO_SHOW", "schedule,CANCELLED", "schedule,PAST",
            "cancel,CHECKED_IN", "cancel,COMPLETED", "cancel,NO_SHOW", "cancel,PAST"})
    void rejectsUnchangeableHospitalReservations(String operation, String state) throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2);
        String id = reserve(accountToken(Role.PATIENT, "가상 환자"), clinic.id(), date, "10:00");
        if (state.equals("CHECKED_IN") || state.equals("COMPLETED")) {
            change(clinic, id, "CHECKED_IN", 1, null).andExpect(status().isOk());
            if (state.equals("COMPLETED")) change(clinic, id, "COMPLETED", 2, "가상 진료 메모").andExpect(status().isOk());
        } else if (state.equals("CANCELLED")) mutate(clinic, id, "cancel", mutationInput("cancel", date, 1)).andExpect(status().isOk());
        else {
            // 테스트 DB에서만 날짜를 어제로 옮겨 진료 시작 뒤의 상태를 준비한다.
            jdbc.update("update barobom.reservations set reservation_date=? where id=?", today().minusDays(1), id);
            if (state.equals("NO_SHOW")) change(clinic, id, "NO_SHOW", 1, null).andExpect(status().isOk());
        }
        Map<String, Object> before = reservationRow(id);
        mutate(clinic, id, operation, mutationInput(operation, date, version(id))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        assertThat(reservationRow(id)).isEqualTo(before);
    }

    /** 두 병원 예약 이동 또는 환자 신규 예약과 같은 칸을 다투면 활성 예약은 한 건만 남는다. */
    @ParameterizedTest @ValueSource(strings = {"hospital", "patient"})
    void serializesHospitalRescheduleAndSlotCompetitor(String competitor) throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2);
        String patient = accountToken(Role.PATIENT, "가상 환자1"), other = accountToken(Role.PATIENT, "가상 환자2");
        String first = reserve(patient, clinic.id(), date, "09:00");
        String second = competitor.equals("hospital") ? reserve(other, clinic.id(), date, "09:30") : null;
        var results = competing(() -> mutate(clinic, first, "schedule", mutationInput("schedule", date, 1)), () -> {
            if (competitor.equals("hospital")) return mutate(clinic, second, "schedule", mutationInput("schedule", date, 1));
            return send(post("/api/v1/patient/reservations").header("Idempotency-Key", UUID.randomUUID().toString()), other,
                    Map.of("hospitalId", clinic.id(), "startsAt", at(date, "10:30")));
        });
        assertThat(results.stream().filter(v -> v.path("httpStatus").asInt() == 409)).hasSize(1);
        assertThat(results.stream().filter(v -> v.path("httpStatus").asInt() < 300)).hasSize(1);
        assertThat(results.stream().filter(v -> v.path("httpStatus").asInt() == 409).findFirst().orElseThrow().path("code").asText()).isEqualTo("SLOT_NOT_AVAILABLE");
        assertThat(jdbc.queryForObject("select count(*) from barobom.reservations where hospital_id=? and reservation_date=? and start_time='10:30' and status<>'CANCELLED'",
                Long.class, clinic.id().toString(), date)).isEqualTo(1);
    }

    /** 환자와 병원이 같은 버전의 예약을 동시에 바꾸면 한 요청만 반영되고 덮어쓰지 않는다. */
    @ParameterizedTest @CsvSource({"schedule,schedule", "schedule,cancel", "cancel,schedule"})
    void serializesHospitalAndPatientMutations(String hospitalAction, String patientAction) throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2); String patient = accountToken(Role.PATIENT, "가상 환자");
        String id = reserve(patient, clinic.id(), date, "10:00");
        var results = competing(() -> mutate(clinic, id, hospitalAction, mutationInput(hospitalAction, date, 1)), () -> {
            String path = "/api/v1/patient/reservations/" + id + "/" + patientAction;
            Object input = patientAction.equals("schedule") ? Map.of("expectedVersion", 1, "startsAt", at(date, "11:00")) : Map.of("expectedVersion", 1);
            return send(patientAction.equals("schedule") ? patch(path) : post(path), patient, input);
        });
        assertThat(results.stream().map(v -> v.path("httpStatus").asInt()).toList()).containsExactlyInAnyOrder(200, 409);
        assertThat(results.stream().filter(v -> v.path("httpStatus").asInt() == 409).findFirst().orElseThrow().path("code").asText()).isEqualTo("CONCURRENT_MODIFICATION");
        JsonNode winner = results.stream().filter(v -> v.path("httpStatus").asInt() == 200).findFirst().orElseThrow();
        assertThat(version(id)).isEqualTo(2);
        assertThat(reservationRow(id).get("status")).isEqualTo(winner.path("status").asText());
        if (winner.path("status").asText().equals("CONFIRMED")) {
            String start = winner.has("startTime") ? winner.path("startTime").asText() : OffsetDateTime.parse(winner.path("startsAt").asText()).toLocalTime().toString();
            assertThat(jdbc.queryForObject("select start_time from barobom.reservations where id=?", LocalTime.class, id)).isEqualTo(LocalTime.parse(start));
        }
    }

    /** 환자와 병원이 동시에 취소해도 최초 취소 기록과 버전 하나만 남고 두 응답은 같은 결과다. */
    @Test void preservesFirstCancellationAcrossHospitalAndPatient() throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2); String patient = accountToken(Role.PATIENT, "가상 환자");
        String id = reserve(patient, clinic.id(), date, "10:00");
        var results = competing(() -> mutate(clinic, id, "cancel", Map.of("expectedVersion", 1, "reason", "병원 사유")),
                () -> send(post("/api/v1/patient/reservations/" + id + "/cancel"), patient, Map.of("expectedVersion", 1, "reason", "환자 사유")));
        for (JsonNode result : results) {
            assertThat(result.path("httpStatus").asInt()).isEqualTo(200);
            assertThat(result.path("status").asText()).isEqualTo("CANCELLED");
            assertThat(result.path("version").asLong()).isEqualTo(2);
        }
        assertThat(results.get(0).path("cancelReason")).isEqualTo(results.get(1).path("cancelReason"));
        Map<String, Object> row = reservationRow(id);
        assertThat(row.get("cancel_reason")).isEqualTo(results.get(0).path("cancelReason").asText());
        assertThat(row.get("status_changed_by")).isEqualTo(row.get("cancel_reason").equals("병원 사유") ? clinic.accountId().toString() : row.get("patient_account_id"));
        assertThat(version(id)).isEqualTo(2);
    }

    /** 새 칸으로 이동하는 요청과 휴무·운영 시간 변경이 겹쳐도 진료 불가능한 칸에 예약을 남기지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"closure", "weekly"})
    void serializesHospitalRescheduleAndOperatingChanges(String operation) throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2), next = operation.equals("closure") ? date.plusDays(1) : date;
        String id = reserve(accountToken(Role.PATIENT, "가상 환자"), clinic.id(), date, "10:00");
        String target = at(next, operation.equals("closure") ? "10:30" : "17:00");
        var results = competing(() -> mutate(clinic, id, "schedule", Map.of("expectedVersion", 1, "startsAt", target)), () -> {
            if (operation.equals("closure")) return send(post("/api/v1/hospital/closures"), clinic.adminToken(), Map.of("date", next.toString()));
            var weekly = new ArrayList<Map<String, Object>>();
            for (int day = 1; day <= 7; day++) weekly.add(Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "16:00"));
            return send(put("/api/v1/hospital/schedule"), clinic.adminToken(), Map.of("weekly", weekly));
        });
        int moved = results.get(0).path("httpStatus").asInt(), changed = results.get(1).path("httpStatus").asInt();
        if (moved == 200) {
            assertThat(changed).isEqualTo(409);
            assertThat(results.get(1).path("code").asText()).isEqualTo("RESERVATION_CONFLICT");
        } else {
            assertThat(moved).isEqualTo(400);
            assertThat(results.get(0).path("code").asText()).isEqualTo("RESERVATION_SLOT_UNAVAILABLE");
            assertThat(changed).isEqualTo(operation.equals("closure") ? 201 : 200);
            assertThat(jdbc.queryForObject("select start_time from barobom.reservations where id=?", LocalTime.class, id)).isEqualTo(LocalTime.of(10, 0));
        }
    }

    /** 실제 DB에 변경을 쓴 직후 저장 예외가 나도 일정·취소 사유·처리자·버전 전체가 복구되는지 확인한다. */
    @ParameterizedTest @ValueSource(strings = {"schedule", "cancel"})
    void rollsBackHospitalMutationsAfterDatabaseFlush(String operation) throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2);
        String id = reserve(accountToken(Role.PATIENT, "가상 환자"), clinic.id(), date, "10:00");
        Map<String, Object> before = reservationRow(id); AtomicBoolean flushed = new AtomicBoolean();
        try {
            doAnswer(invocation -> {
                // 1. 실제 MySQL UPDATE를 실행하고 바뀐 상태·시각을 확인한 뒤 저장 실패를 재현한다.
                reservations.flush();
                String column = operation.equals("schedule") ? "start_time" : "status";
                assertThat(jdbc.queryForObject("select cast(" + column + " as char) from barobom.reservations where id=?", String.class, id))
                        .isEqualTo(operation.equals("schedule") ? "10:30:00" : "CANCELLED");
                flushed.set(true);
                throw new DataIntegrityViolationException("controlled hospital reservation storage failure");
            }).when(reservations).saveAndFlush(any(Reservation.class));
            mutate(clinic, id, operation, mutationInput(operation, date, 1)).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
            // 2. 트랜잭션 종료 뒤 변경 전 행과 버전이 그대로인지 확인한다.
            assertThat(flushed.get()).isTrue();
            assertThat(reservationRow(id)).isEqualTo(before);
        } finally { reset(reservations); }
    }

    /** 칸 검사 뒤에도 DB UNIQUE가 중복을 막으면 409로 안내하고 기존 일정을 롤백한다. */
    @Test void handlesDatabaseSlotConflictWithoutLosingOriginalSchedule() throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(2); String patient = accountToken(Role.PATIENT, "가상 환자");
        String id = reserve(patient, clinic.id(), date, "10:00"); reserve(patient, clinic.id(), date, "10:30");
        Map<String, Object> before = reservationRow(id);
        try {
            // 칸 검사만 OPEN으로 제어하고 실제 MySQL의 중복 제약은 그대로 사용한다.
            doReturn(SlotCalculator.Reason.OPEN).when(slots).check(clinic.id(), date, LocalTime.of(10, 30), UUID.fromString(id));
            mutate(clinic, id, "schedule", mutationInput("schedule", date, 1)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLOT_NOT_AVAILABLE"));
            assertThat(reservationRow(id)).isEqualTo(before);
        } finally { reset(slots); }
    }

    /** 병원 예약 상세는 하루 목록과 같은 형식이고 진료 메모·작성 시각을 포함한다. 다른 병원·없는 예약은 404, 잘못된 ID는 400이다. */
    @Test void showsOwnReservationDetail() throws Exception {
        Clinic clinic = clinic(), other = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(2);
        String id = body(send(post("/api/v1/patient/reservations").header("Idempotency-Key", UUID.randomUUID().toString()), patient,
                Map.of("hospitalId", clinic.id(), "startsAt", at(date, "10:00"), "symptom", "기침과 미열")).andExpect(status().isCreated()))
                .path("reservationId").asText();
        // 1. 상세는 하루 목록의 같은 예약과 같은 값이며 화면에 필요한 증상·초진·마스킹 연락처를 준다.
        JsonNode detail = body(send(get("/api/v1/hospital/reservations/" + id), clinic.adminToken(), null).andExpect(status().isOk()));
        assertThat(detail).isEqualTo(day(clinic, date, null).path("items").get(0));
        assertThat(detail.path("reservationId").asText()).isEqualTo(id);
        assertThat(detail.path("startTime").asText()).isEqualTo("10:00");
        assertThat(detail.path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(detail.path("symptom").asText()).isEqualTo("기침과 미열");
        assertThat(detail.path("isFirstVisit").asBoolean()).isTrue();
        assertThat(detail.path("maskedPhoneNumber").asText()).isEqualTo("010-****-5678");
        assertThat(detail.path("memo").isNull() && detail.path("memoWrittenAt").isNull() && detail.path("cancelledBy").isNull()).isTrue();
        assertThat(detail.path("version").asLong()).isEqualTo(1);
        assertThat(detail.has("phoneNumber") || detail.has("email")).isFalse();
        // 2. 다른 병원·없는 예약은 같은 404, 잘못된 UUID는 400이다.
        send(get("/api/v1/hospital/reservations/" + id), other.adminToken(), null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
        send(get("/api/v1/hospital/reservations/" + UUID.randomUUID()), clinic.adminToken(), null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
        send(get("/api/v1/hospital/reservations/invalid-id"), clinic.adminToken(), null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        // 3. 진료 완료 후에는 메모와 +09:00 작성 시각이 보인다.
        change(clinic, id, "CHECKED_IN", 1, null).andExpect(status().isOk());
        change(clinic, id, "COMPLETED", 2, "가상 진료 메모").andExpect(status().isOk());
        JsonNode completed = body(send(get("/api/v1/hospital/reservations/" + id), clinic.adminToken(), null).andExpect(status().isOk()));
        assertThat(completed.path("memo").asText()).isEqualTo("가상 진료 메모");
        assertThat(completed.path("memoWrittenAt").asText()).endsWith("+09:00");
    }

    /** 병원용 예약 가능 시간은 환자용과 같은 계산·형식이며 excludeReservationId의 칸만 빈 칸으로 본다. 다른 병원 예약 ID는 404다. */
    @Test void showsOwnAvailabilityExcludingReservation() throws Exception {
        Clinic clinic = clinic(), other = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(2);
        String id = reserve(patient, clinic.id(), date, "10:00");
        // 1. 제외 없이 조회하면 환자용 응답과 같고 예약된 칸은 FULL이다.
        JsonNode hospitalView = body(send(get("/api/v1/hospital/availability").param("date", date.toString()), clinic.adminToken(), null)
                .andExpect(status().isOk()));
        JsonNode patientView = body(send(get("/api/v1/hospitals/" + clinic.id() + "/availability").param("date", date.toString()), patient, null)
                .andExpect(status().isOk()));
        assertThat(hospitalView).isEqualTo(patientView);
        assertThat(hospitalView.path("hospitalId").asText()).isEqualTo(clinic.id().toString());
        JsonNode full = hospitalView.path("slots").get(2);
        assertThat(full.path("startsAt").asText()).isEqualTo(at(date, "10:00"));
        assertThat(full.path("reason").asText()).isEqualTo("FULL");
        // 2. 변경할 예약을 제외하면 그 칸만 OPEN으로 바뀐다.
        JsonNode excluded = body(send(get("/api/v1/hospital/availability").param("date", date.toString()).param("excludeReservationId", id),
                clinic.adminToken(), null).andExpect(status().isOk()));
        assertThat(excluded.path("slots").get(2).path("reason").asText()).isEqualTo("OPEN");
        assertThat(excluded.path("slots").get(2).path("bookable").asBoolean()).isTrue();
        for (int i = 0; i < excluded.path("slots").size(); i++) {
            if (i != 2) assertThat(excluded.path("slots").get(i)).isEqualTo(hospitalView.path("slots").get(i));
        }
        // 3. 다른 병원·없는 예약 ID는 404, 날짜 누락·잘못된 ID는 400이다.
        send(get("/api/v1/hospital/availability").param("date", date.toString()).param("excludeReservationId", id), other.adminToken(), null)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
        send(get("/api/v1/hospital/availability").param("date", date.toString()).param("excludeReservationId", UUID.randomUUID().toString()),
                clinic.adminToken(), null).andExpect(status().isNotFound());
        send(get("/api/v1/hospital/availability"), clinic.adminToken(), null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        send(get("/api/v1/hospital/availability").param("date", date.toString()).param("excludeReservationId", "invalid-id"),
                clinic.adminToken(), null).andExpect(status().isBadRequest());
    }

    /** 환자 취소와 병원 취소를 구분해 환자 목록·상세, 병원 상세·하루 목록·환자 이력에 같은 취소 주체를 보이고 칸은 다른 환자가 다시 예약한다. */
    @Test void distinguishesPatientAndHospitalCancellation() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(2);
        String byHospital = reserve(patient, clinic.id(), date, "10:00"), byPatient = reserve(patient, clinic.id(), date, "10:30");
        mutate(clinic, byHospital, "cancel", Map.of("expectedVersion", 1, "reason", "병원 일정 조정")).andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledBy").value("HOSPITAL"));
        send(post("/api/v1/patient/reservations/" + byPatient + "/cancel"), patient, Map.of("expectedVersion", 1)).andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledBy").value("PATIENT"));
        // 1. DB에는 처리 계정과 별도로 취소 주체가 남는다.
        assertThat(jdbc.queryForObject("select cancelled_by_role from barobom.reservations where id=?", String.class, byHospital)).isEqualTo("HOSPITAL");
        assertThat(jdbc.queryForObject("select cancelled_by_role from barobom.reservations where id=?", String.class, byPatient)).isEqualTo("PATIENT");
        // 2. 환자 상세·지난 예약 목록에 취소 주체와 사유가 보인다.
        send(get("/api/v1/patient/reservations/" + byHospital), patient, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledBy").value("HOSPITAL")).andExpect(jsonPath("$.cancelReason").value("병원 일정 조정"));
        Map<String, JsonNode> past = new HashMap<>();
        body(send(get("/api/v1/patient/reservations").param("period", "PAST"), patient, null).andExpect(status().isOk()))
                .path("items").forEach(item -> past.put(item.path("reservationId").asText(), item));
        assertThat(past.get(byHospital).path("cancelledBy").asText()).isEqualTo("HOSPITAL");
        assertThat(past.get(byHospital).path("cancelReason").asText()).isEqualTo("병원 일정 조정");
        assertThat(past.get(byPatient).path("cancelledBy").asText()).isEqualTo("PATIENT");
        assertThat(past.get(byPatient).path("cancelReason").isNull()).isTrue();
        // 3. 병원 상세·하루 목록·환자 이력도 같은 값을 보인다.
        send(get("/api/v1/hospital/reservations/" + byPatient), clinic.adminToken(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledBy").value("PATIENT"));
        Map<String, String> listed = new HashMap<>();
        day(clinic, date, null).path("items").forEach(item -> listed.put(item.path("reservationId").asText(), item.path("cancelledBy").asText()));
        assertThat(listed).containsEntry(byHospital, "HOSPITAL").containsEntry(byPatient, "PATIENT");
        String patientId = jdbc.queryForObject("select patient_account_id from barobom.reservations where id=?", String.class, byHospital);
        Map<String, String> history = new HashMap<>();
        body(send(get("/api/v1/hospital/patients/" + patientId + "/reservations"), clinic.adminToken(), null).andExpect(status().isOk()))
                .path("items").forEach(item -> history.put(item.path("reservationId").asText(), item.path("cancelledBy").asText()));
        assertThat(history).containsEntry(byHospital, "HOSPITAL").containsEntry(byPatient, "PATIENT");
        // 4. 병원이 취소한 칸은 다른 환자가 다시 예약할 수 있다.
        reserve(accountToken(Role.PATIENT, "가상 다른 환자"), clinic.id(), date, "10:00");
    }

    /** 환자는 병원 상세·병원용 가능 시간을, 병원 담당자는 환자용 가능 시간·내 예약을 호출할 수 없다. */
    @Test void separatesPatientAndHospitalReadPaths() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT, "가상 환자"); LocalDate date = today().plusDays(2);
        String id = reserve(patient, clinic.id(), date, "10:00");
        send(get("/api/v1/hospital/reservations/" + id), patient, null).andExpect(status().isForbidden());
        send(get("/api/v1/hospital/availability").param("date", date.toString()), patient, null).andExpect(status().isForbidden());
        send(get("/api/v1/hospitals/" + clinic.id() + "/availability").param("date", date.toString()), clinic.adminToken(), null)
                .andExpect(status().isForbidden());
        send(get("/api/v1/patient/reservations/" + id), clinic.adminToken(), null).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/hospital/reservations/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/hospital/availability").param("date", date.toString())).andExpect(status().isUnauthorized());
        // Swagger에 두 경로와 새 응답 필드가 문서화된다.
        JsonNode document = body(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        assertThat(document.path("paths").path("/api/v1/hospital/reservations/{reservationId}").path("get").path("summary").asText()).isEqualTo("병원 예약 상세");
        assertThat(document.path("paths").path("/api/v1/hospital/availability").path("get").path("summary").asText()).isEqualTo("병원 예약 가능 시간");
        JsonNode hospital = document.path("components").path("schemas").path("HospitalReservation").path("properties");
        assertThat(hospital.path("cancelledBy").toString()).contains("null");
        assertThat(hospital.path("memoWrittenAt").toString()).contains("date-time");
    }

    /** Swagger의 병원 전용 두 경로·권한·UUID·공통 입력 모델·병원 응답 모델과 실제 필드를 확인한다. */
    @Test void documentsHospitalScheduleAndCancellationApis() throws Exception {
        JsonNode document = body(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        JsonNode schemas = document.path("components").path("schemas");
        for (String operation : List.of("schedule", "cancel")) {
            JsonNode endpoint = document.path("paths").path("/api/v1/hospital/reservations/{reservationId}/" + operation)
                    .path(operation.equals("schedule") ? "patch" : "post");
            assertThat(endpoint.path("summary").asText()).isEqualTo(operation.equals("schedule") ? "병원 예약 일정 변경" : "병원 예약 취소");
            assertThat(endpoint.path("security").get(0).has("bearerAuth")).isTrue();
            assertThat(endpoint.path("parameters")).hasSize(1);
            assertThat(endpoint.path("parameters").get(0).path("name").asText()).isEqualTo("reservationId");
            assertThat(endpoint.path("parameters").get(0).path("schema").path("format").asText()).isEqualTo("uuid");
            String input = operation.equals("schedule") ? "ReservationReschedule" : "ReservationCancel";
            assertThat(endpoint.path("requestBody").path("required").asBoolean()).isTrue();
            assertThat(endpoint.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asText()).isEqualTo("#/components/schemas/" + input);
            assertThat(schemas.path(input).path("properties")).hasSize(2);
            assertThat(schemas.path(input).path("required").toString()).contains("expectedVersion");
            assertThat(schemas.path(input).path("properties").path("expectedVersion").path("minimum").asLong()).isEqualTo(1);
            JsonNode response = endpoint.path("responses").path("200").path("content").elements().next().path("schema");
            assertThat(response.path("$ref").asText()).isEqualTo("#/components/schemas/HospitalReservation");
            for (String code : List.of("200", "400", "401", "403", "404", "409", "503")) assertThat(endpoint.path("responses").has(code)).isTrue();
        }
        assertThat(schemas.path("ReservationReschedule").path("required").toString()).contains("startsAt");
        assertThat(schemas.path("ReservationReschedule").path("properties").path("startsAt").path("format").asText()).isEqualTo("date-time");
        assertThat(schemas.path("ReservationCancel").path("properties").path("reason").path("maxLength").asInt()).isEqualTo(200);
        JsonNode hospital = schemas.path("HospitalReservation").path("properties");
        assertThat(hospital.has("maskedPhoneNumber")).isTrue(); assertThat(hospital.has("phoneNumber")).isFalse();
        assertThat(hospital.path("cancelReason").path("type").toString()).contains("null");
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
