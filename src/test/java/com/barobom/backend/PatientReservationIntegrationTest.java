package com.barobom.backend;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.*;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 실제 MySQL·가입·승인·로그인으로 예약 가능 시간, 예약 생성·멱등성·동시성, 일정 변경·취소, 본인 분리, 운영 일정 충돌을 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class PatientReservationIntegrationTest {
    private static final String RESERVATIONS = "/api/v1/patient/reservations";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicLong BUSINESS = new AtomicLong(8000000000L);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired PasswordEncoder passwords;

    /** 승인된 병원과 담당자 토큰이다. */
    private record Clinic(UUID id, String adminToken) { }

    /** 테스트 DB에만 역할을 준비하고 로그인 토큰을 반환한다. */
    private String accountToken(Role role) throws Exception {
        var value = accounts.saveAndFlush(UserAccount.patient(UUID.randomUUID() + "@example.invalid", passwords.encode(PASSWORD),
                "가상 환자", "01000000000", "v1", "v1", Instant.now()));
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

    /** 가입·승인 후 매일 09:00–18:00, 점심 13:00–14:00으로 일정을 바꾼 병원을 만든다. 요일과 무관하게 테스트한다. */
    private Clinic clinic() throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        var hours = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) hours.add(Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:00",
                "breakStart", "13:00", "breakEnd", "14:00"));
        var input = Map.of("account", Map.of("email", email, "password", PASSWORD, "name", "가상 담당자", "phoneNumber", "01000000000",
                "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1")),
                "hospital", Map.of("name", "가상 예약 병원", "departmentCode", "INTERNAL_MEDICINE", "latitude", 37.4765, "longitude", 126.9816, "businessRegistrationNumber", Long.toString(BUSINESS.incrementAndGet()),
                        "address", "가상 기본 주소", "addressDetail", "가상 2층", "phoneNumber", "02-000-0000"),
                "hospitalInfoAgreement", Map.of("agreed", true, "version", "v1"), "operatingHours", hours);
        JsonNode application = body(mvc.perform(post("/api/v1/hospital-applications").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(input))).andExpect(status().isCreated()));
        JsonNode approved = body(mvc.perform(post("/api/v1/admin/hospital-applications/" + application.path("id").asText() + "/approve")
                .header("Authorization", "Bearer " + accountToken(Role.SYSTEM_ADMIN))).andExpect(status().isOk()));
        return new Clinic(UUID.fromString(approved.path("approvedHospitalId").asText()), login(email));
    }

    /** Asia/Seoul 날짜·시각을 +09:00 ISO 문자열로 만든다. */
    private String at(LocalDate date, String time) {
        return date.atTime(LocalTime.parse(time)).atZone(SEOUL).toOffsetDateTime()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX"));
    }

    /** 병원 기준 오늘이다. */
    private LocalDate today() { return LocalDate.now(SEOUL); }

    /** 인증 헤더와 JSON 본문을 붙인 요청을 수행한다. */
    private ResultActions send(MockHttpServletRequestBuilder request, String token, Object input) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (input != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input));
        return mvc.perform(request);
    }

    /** 예약을 생성한다. */
    private ResultActions reserve(String token, String key, UUID hospitalId, String startsAt) throws Exception {
        return send(post(RESERVATIONS).header("Idempotency-Key", key), token, Map.of("hospitalId", hospitalId, "startsAt", startsAt));
    }

    /** 예약 가능 시간을 조회한다. */
    private JsonNode availability(String token, UUID hospitalId, LocalDate date) throws Exception {
        return body(send(get("/api/v1/hospitals/" + hospitalId + "/availability").param("date", date.toString()), token, null).andExpect(status().isOk()));
    }

    /** 칸 목록에서 시작 시각의 판정을 찾는다. */
    private String reasonAt(JsonNode availability, LocalDate date, String time) {
        for (JsonNode slot : availability.path("slots")) if (slot.path("startsAt").asText().equals(at(date, time))) return slot.path("reason").asText();
        return "MISSING";
    }

    /** 새 키를 만든다. */
    private String key() { return UUID.randomUUID().toString(); }

    /** 가능 시간 조회 → 생성 → 상세·목록의 기본 흐름과 응답 필드를 확인한다. 환자 응답에 메모는 없다. */
    @Test void showsAvailabilityAndCreatesReservation() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT); LocalDate date = today().plusDays(2);
        // 1. 칸은 09:00부터 30분 간격이고 점심 두 칸은 LUNCH다.
        JsonNode before = availability(patient, clinic.id(), date);
        assertThat(before.path("closed").asBoolean()).isFalse();
        assertThat(before.path("timezone").asText()).isEqualTo("Asia/Seoul");
        assertThat(before.path("slots")).hasSize(18);
        assertThat(reasonAt(before, date, "13:00")).isEqualTo("LUNCH");
        assertThat(reasonAt(before, date, "10:00")).isEqualTo("OPEN");
        // 2. 예약하면 확정·버전 1이며 병원 정보가 함께 온다. 예약자 ID·메모는 응답하지 않는다.
        JsonNode created = body(send(post(RESERVATIONS).header("Idempotency-Key", key()), patient,
                Map.of("hospitalId", clinic.id(), "startsAt", at(date, "10:00"), "symptom", "  기침과 미열  ")).andExpect(status().isCreated()));
        assertThat(created.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(created.path("version").asLong()).isEqualTo(1);
        assertThat(created.path("startsAt").asText()).isEqualTo(at(date, "10:00"));
        assertThat(created.path("endsAt").asText()).isEqualTo(at(date, "10:30"));
        assertThat(created.path("hospitalAddress").asText()).isEqualTo("가상 기본 주소 가상 2층");
        assertThat(created.path("symptom").asText()).isEqualTo("기침과 미열");
        assertThat(created.path("isToday").asBoolean()).isFalse();
        assertThat(created.has("memo") || created.has("patientAccountId") || created.has("idempotencyKey")).isFalse();
        // 3. 예약한 칸은 FULL이고 상세·다가오는 목록에 나온다.
        assertThat(reasonAt(availability(patient, clinic.id(), date), date, "10:00")).isEqualTo("FULL");
        String id = created.path("reservationId").asText();
        send(get(RESERVATIONS + "/" + id), patient, null).andExpect(status().isOk()).andExpect(jsonPath("$.reservationId").value(id));
        JsonNode upcoming = body(send(get(RESERVATIONS), patient, null).andExpect(status().isOk()));
        assertThat(upcoming.path("totalElements").asInt()).isEqualTo(1);
        assertThat(upcoming.path("items").get(0).path("reservationId").asText()).isEqualTo(id);
        send(get(RESERVATIONS).param("period", "PAST"), patient, null).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        send(get(RESERVATIONS).param("period", "SOON"), patient, null).andExpect(status().isBadRequest());
    }

    /** 같은 키·같은 본문은 기존 예약을 반환하고 다른 본문은 409이며 키 형식 오류·누락은 400이다. */
    @Test void enforcesIdempotencyKey() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT); LocalDate date = today().plusDays(3); String key = key();
        String first = body(reserve(patient, key, clinic.id(), at(date, "11:00")).andExpect(status().isCreated())).path("reservationId").asText();
        // 같은 순간을 다른 오프셋으로 보내도 같은 요청이다.
        String sameInstant = date.atTime(2, 0).atOffset(ZoneOffset.UTC).toString();
        reserve(patient, key, clinic.id(), sameInstant).andExpect(status().isCreated()).andExpect(jsonPath("$.reservationId").value(first));
        reserve(patient, key, clinic.id(), at(date, "11:30")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(jdbc.queryForObject("select count(*) from barobom.reservations where hospital_id=?", Integer.class, clinic.id().toString())).isEqualTo(1);
        // 다른 환자는 같은 키를 따로 쓸 수 있다.
        reserve(accountToken(Role.PATIENT), key, clinic.id(), at(date, "11:30")).andExpect(status().isCreated());
        reserve(patient, "short", clinic.id(), at(date, "12:00")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        send(post(RESERVATIONS), patient, Map.of("hospitalId", clinic.id(), "startsAt", at(date, "12:00")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    /** 점심·지난 날짜·14일 밖·칸 경계 밖·임시 휴무는 400, 없는 병원은 404다. */
    @Test void rejectsUnavailableSlots() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT); LocalDate date = today().plusDays(4);
        send(post("/api/v1/hospital/closures"), clinic.adminToken(), Map.of("date", today().plusDays(5).toString())).andExpect(status().isCreated());
        for (String startsAt : List.of(at(date, "13:00"), at(date, "13:30"), at(today().minusDays(1), "10:00"), at(today().plusDays(14), "10:00"),
                at(date, "10:15"), at(date, "18:00"), at(date, "08:30"), at(today().plusDays(5), "10:00"), date.atTime(10, 0, 30).atZone(SEOUL).toOffsetDateTime().toString())) {
            reserve(patient, key(), clinic.id(), startsAt).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RESERVATION_SLOT_UNAVAILABLE"));
        }
        assertThat(availability(patient, clinic.id(), today().plusDays(5)).path("closed").asBoolean()).isTrue();
        reserve(patient, key(), UUID.randomUUID(), at(date, "10:00")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("HOSPITAL_NOT_FOUND"));
        send(get("/api/v1/hospitals/" + UUID.randomUUID() + "/availability").param("date", date.toString()), patient, null)
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select count(*) from barobom.reservations where hospital_id=?", Integer.class, clinic.id().toString())).isZero();
    }

    /** 다른 환자 둘이 같은 칸을 동시에 예약하면 한 건만 성공하고 나머지는 409다. */
    @Test void allowsOnlyOneConcurrentBookingPerSlot() throws Exception {
        Clinic clinic = clinic(); LocalDate date = today().plusDays(6); String first = accountToken(Role.PATIENT), second = accountToken(Role.PATIENT);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            var results = new ArrayList<Future<Integer>>();
            for (String token : List.of(first, second)) results.add(pool.submit(() -> { start.await();
                return reserve(token, key(), clinic.id(), at(date, "15:00")).andReturn().getResponse().getStatus(); }));
            start.countDown();
            var statuses = new ArrayList<Integer>();
            for (var result : results) statuses.add(result.get(30, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally { pool.shutdownNow(); }
        assertThat(jdbc.queryForObject("select count(*) from barobom.reservations where hospital_id=? and status<>'CANCELLED'", Integer.class,
                clinic.id().toString())).isEqualTo(1);
    }

    /** 일정 변경은 직전 일정을 남기고 버전을 올린다. 버전 불일치·같은 시간·다른 예약과 충돌은 거부하며 기존 예약을 유지한다. */
    @Test void reschedulesWithVersionAndKeepsOriginalOnConflict() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT), other = accountToken(Role.PATIENT); LocalDate date = today().plusDays(7);
        String id = body(reserve(patient, key(), clinic.id(), at(date, "10:00")).andExpect(status().isCreated())).path("reservationId").asText();
        reserve(other, key(), clinic.id(), at(date, "11:00")).andExpect(status().isCreated());
        String path = RESERVATIONS + "/" + id + "/schedule";
        // 1. 버전이 다르면 409이고 바뀌지 않는다.
        send(patch(path), patient, Map.of("startsAt", at(date, "10:30"), "expectedVersion", 2)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        // 2. 다른 환자가 잡은 칸이면 409이고 기존 예약은 그대로다. 같은 시간은 400이다.
        send(patch(path), patient, Map.of("startsAt", at(date, "11:00"), "expectedVersion", 1)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLOT_NOT_AVAILABLE"));
        send(patch(path), patient, Map.of("startsAt", at(date, "10:00"), "expectedVersion", 1)).andExpect(status().isBadRequest());
        send(patch(path), patient, Map.of("startsAt", at(date, "13:00"), "expectedVersion", 1)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RESERVATION_SLOT_UNAVAILABLE"));
        send(get(RESERVATIONS + "/" + id), patient, null).andExpect(jsonPath("$.startsAt").value(at(date, "10:00"))).andExpect(jsonPath("$.version").value(1));
        // 3. 성공하면 직전 일정이 남고 버전이 2가 되며 이전 칸은 다시 비어 있다.
        JsonNode moved = body(send(patch(path), patient, Map.of("startsAt", at(date, "10:30"), "expectedVersion", 1)).andExpect(status().isOk()));
        assertThat(moved.path("startsAt").asText()).isEqualTo(at(date, "10:30"));
        assertThat(moved.path("previousStartsAt").asText()).isEqualTo(at(date, "10:00"));
        assertThat(moved.path("version").asLong()).isEqualTo(2);
        JsonNode slots = availability(patient, clinic.id(), date);
        assertThat(reasonAt(slots, date, "10:00")).isEqualTo("OPEN");
        assertThat(reasonAt(slots, date, "10:30")).isEqualTo("FULL");
    }

    /** 취소는 기록을 남기고 재요청은 같은 결과다. 취소된 칸은 다시 예약할 수 있고 취소된 예약은 변경할 수 없다. */
    @Test void cancelsIdempotentlyAndFreesSlot() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT); LocalDate date = today().plusDays(8);
        String id = body(reserve(patient, key(), clinic.id(), at(date, "16:00")).andExpect(status().isCreated())).path("reservationId").asText();
        send(post(RESERVATIONS + "/" + id + "/cancel"), patient, Map.of("expectedVersion", 5)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        JsonNode cancelled = body(send(post(RESERVATIONS + "/" + id + "/cancel"), patient, Map.of("expectedVersion", 1, "reason", " 일정 변경 "))
                .andExpect(status().isOk()));
        assertThat(cancelled.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.path("cancelReason").asText()).isEqualTo("일정 변경");
        var recorded = jdbc.queryForMap("select status_changed_by,status_changed_at from barobom.reservations where id=?", id);
        // 같은 취소를 다시 보내면 버전과 관계없이 기존 기록 그대로 200이다.
        send(post(RESERVATIONS + "/" + id + "/cancel"), patient, Map.of("expectedVersion", 1)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(cancelled.path("version").asLong()));
        assertThat(jdbc.queryForMap("select status_changed_by,status_changed_at from barobom.reservations where id=?", id)).isEqualTo(recorded);
        send(patch(RESERVATIONS + "/" + id + "/schedule"), patient, Map.of("startsAt", at(date, "16:30"), "expectedVersion", cancelled.path("version").asLong()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        // 취소된 칸은 다른 환자가 다시 예약할 수 있다. 취소 행은 삭제하지 않는다.
        reserve(accountToken(Role.PATIENT), key(), clinic.id(), at(date, "16:00")).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("select count(*) from barobom.reservations where hospital_id=?", Integer.class, clinic.id().toString())).isEqualTo(2);
        send(get(RESERVATIONS).param("period", "PAST"), patient, null).andExpect(jsonPath("$.items[0].reservationId").value(id));
    }

    /** 다른 환자의 예약은 조회·변경·취소 모두 404이고 바뀌지 않는다. */
    @Test void hidesOtherPatientsReservations() throws Exception {
        Clinic clinic = clinic(); String owner = accountToken(Role.PATIENT), stranger = accountToken(Role.PATIENT); LocalDate date = today().plusDays(9);
        String id = body(reserve(owner, key(), clinic.id(), at(date, "09:00")).andExpect(status().isCreated())).path("reservationId").asText();
        send(get(RESERVATIONS + "/" + id), stranger, null).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
        send(patch(RESERVATIONS + "/" + id + "/schedule"), stranger, Map.of("startsAt", at(date, "09:30"), "expectedVersion", 1)).andExpect(status().isNotFound());
        send(post(RESERVATIONS + "/" + id + "/cancel"), stranger, Map.of("expectedVersion", 1)).andExpect(status().isNotFound());
        send(get(RESERVATIONS + "/" + UUID.randomUUID()), owner, null).andExpect(status().isNotFound());
        send(get(RESERVATIONS), stranger, null).andExpect(jsonPath("$.totalElements").value(0));
        send(get(RESERVATIONS + "/" + id), owner, null).andExpect(jsonPath("$.status").value("CONFIRMED"));
    }

    /** 운영 일정 변경·임시 휴무가 기존 확정 예약과 충돌하면 409이고 일정·예약은 그대로다. 취소 후에는 가능하다. */
    @Test void rejectsScheduleChangesThatConflictWithReservations() throws Exception {
        Clinic clinic = clinic(); String patient = accountToken(Role.PATIENT); LocalDate date = today().plusDays(10);
        String id = body(reserve(patient, key(), clinic.id(), at(date, "17:00")).andExpect(status().isCreated())).path("reservationId").asText();
        // 1. 17:00 예약이 진료 시간 밖으로 밀려나는 일정 변경은 거부한다.
        JsonNode before = body(send(get("/api/v1/hospital/schedule"), clinic.adminToken(), null));
        var shorter = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) shorter.add(Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "16:00"));
        send(put("/api/v1/hospital/schedule"), clinic.adminToken(), Map.of("weekly", shorter)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_CONFLICT"));
        assertThat(body(send(get("/api/v1/hospital/schedule"), clinic.adminToken(), null))).isEqualTo(before);
        // 2. 예약이 남는 일정 변경(점심 없애기)은 가능하다.
        var noLunch = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) noLunch.add(Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:00"));
        send(put("/api/v1/hospital/schedule"), clinic.adminToken(), Map.of("weekly", noLunch)).andExpect(status().isOk());
        // 3. 그날 임시 휴무도 거부하며 예약은 그대로다. 취소 후에는 지정할 수 있다.
        send(post("/api/v1/hospital/closures"), clinic.adminToken(), Map.of("date", date.toString())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_CONFLICT"));
        send(get(RESERVATIONS + "/" + id), patient, null).andExpect(jsonPath("$.status").value("CONFIRMED"));
        send(post(RESERVATIONS + "/" + id + "/cancel"), patient, Map.of("expectedVersion", 1)).andExpect(status().isOk());
        send(post("/api/v1/hospital/closures"), clinic.adminToken(), Map.of("date", date.toString())).andExpect(status().isCreated());
        send(put("/api/v1/hospital/schedule"), clinic.adminToken(), Map.of("weekly", shorter)).andExpect(status().isOk());
    }

    /** 병원 탐색·예약 경로는 ACTIVE 환자만 쓴다. 병원 담당자·관리자는 403, 미로그인은 401이다. */
    @ParameterizedTest @ValueSource(strings = {"anonymous", "HOSPITAL_ADMIN", "SYSTEM_ADMIN", "approvedHospital"})
    void restrictsToPatients(String role) throws Exception {
        Clinic clinic = clinic();
        String token = switch (role) {
            case "anonymous" -> null;
            case "approvedHospital" -> clinic.adminToken();
            default -> accountToken(Role.valueOf(role));
        };
        var requests = List.<MockHttpServletRequestBuilder>of(
                get("/api/v1/hospitals/" + clinic.id() + "/availability").param("date", today().plusDays(1).toString()),
                get(RESERVATIONS), get(RESERVATIONS + "/" + UUID.randomUUID()),
                post(RESERVATIONS).header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("hospitalId", clinic.id(), "startsAt", at(today().plusDays(1), "10:00")))));
        for (var request : requests) {
            if (token != null) request.header("Authorization", "Bearer " + token);
            mvc.perform(request).andExpect(token == null ? status().isUnauthorized() : status().isForbidden());
        }
        assertThat(jdbc.queryForObject("select count(*) from barobom.reservations where hospital_id=?", Integer.class, clinic.id().toString())).isZero();
    }
}
