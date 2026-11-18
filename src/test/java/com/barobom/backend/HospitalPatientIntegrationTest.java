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

/** 실제 MySQL·예약 API로 소속 환자 목록·이력이 이 병원 예약만 담는지, 관리자 회원 목록의 예약 수가 채워지는지 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class HospitalPatientIntegrationTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicLong BUSINESS = new AtomicLong(8800000000L);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired PasswordEncoder passwords;

    /** 승인된 병원과 담당자 토큰이다. */
    private record Clinic(UUID id, String adminToken) { }
    /** 환자 계정 ID와 토큰이다. */
    private record Patient(UUID id, String token) { }

    /** 테스트 DB에만 계정을 준비하고 로그인한다. */
    private Patient account(Role role, String name) throws Exception {
        var value = accounts.saveAndFlush(UserAccount.patient(UUID.randomUUID() + "@example.invalid", passwords.encode(PASSWORD),
                name, "01012345678", "v1", "v1", Instant.now()));
        if (role != Role.PATIENT) jdbc.update("update barobom.user_accounts set role=? where id=?", role.name(), value.getId().toString());
        return new Patient(value.getId(), login(value.getEmail()));
    }

    /** 실제 로그인 토큰을 메모리에서만 사용한다. */
    private String login(String email) throws Exception {
        return body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", PASSWORD)))).andExpect(status().isOk())).path("accessToken").asText();
    }

    /** 응답 JSON을 읽되 실패 시 전체 요청·응답을 출력하지 않는다. */
    private JsonNode body(ResultActions result) throws Exception { return json.readTree(result.andReturn().getResponse().getContentAsByteArray()); }

    /** 가입·승인으로 매일 09:00–18:00 병원을 만든다. */
    private Clinic clinic() throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        var hours = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) hours.add(Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:00"));
        var input = Map.of("account", Map.of("email", email, "password", PASSWORD, "name", "가상 담당자", "phoneNumber", "01000000000",
                "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1")),
                "hospital", Map.of("name", "가상 환자관리 병원", "departmentCode", "INTERNAL_MEDICINE", "latitude", 37.4765, "longitude", 126.9816, "businessRegistrationNumber", Long.toString(BUSINESS.incrementAndGet()),
                        "address", "가상 기본 주소", "phoneNumber", "02-000-0000"),
                "hospitalInfoAgreement", Map.of("agreed", true, "version", "v1"), "operatingHours", hours);
        JsonNode application = body(mvc.perform(post("/api/v1/hospital-applications").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(input))).andExpect(status().isCreated()));
        JsonNode approved = body(mvc.perform(post("/api/v1/admin/hospital-applications/" + application.path("id").asText() + "/approve")
                .header("Authorization", "Bearer " + account(Role.SYSTEM_ADMIN, "가상 관리자").token())).andExpect(status().isOk()));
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
    private String reserve(Patient patient, Clinic clinic, LocalDate date, String time) throws Exception {
        return body(send(post("/api/v1/patient/reservations").header("Idempotency-Key", UUID.randomUUID().toString()), patient.token(),
                Map.of("hospitalId", clinic.id(), "startsAt", at(date, time))).andExpect(status().isCreated())).path("reservationId").asText();
    }

    /** 병원 기준 오늘이다. */
    private LocalDate today() { return LocalDate.now(SEOUL); }

    /** 목록은 이 병원에 예약한 환자만 최근 예약일 순으로, 이력은 이 병원 예약만 메모와 함께 반환한다. */
    @Test void listsOnlyOwnPatientsAndHistory() throws Exception {
        Clinic clinic = clinic(), other = clinic(); String prefix = UUID.randomUUID().toString().substring(0, 8);
        Patient regular = account(Role.PATIENT, prefix + " 단골"), fresh = account(Role.PATIENT, prefix + " 신규"),
                elsewhere = account(Role.PATIENT, prefix + " 타병원");
        LocalDate date = today().plusDays(2);
        // 1. 단골은 이 병원 2건(1건 진료 완료)과 다른 병원 1건, 신규는 이 병원 1건, 타병원 환자는 다른 병원만 예약한다.
        String visited = reserve(regular, clinic, date, "09:00");
        reserve(regular, clinic, date.plusDays(3), "10:00");
        String foreign = reserve(regular, other, date, "11:00");
        reserve(fresh, clinic, date.plusDays(1), "09:00");
        reserve(elsewhere, other, date, "09:00");
        send(patch("/api/v1/hospital/reservations/" + visited + "/status"), clinic.adminToken(), Map.of("status", "CHECKED_IN", "expectedVersion", 1)).andExpect(status().isOk());
        send(patch("/api/v1/hospital/reservations/" + visited + "/status"), clinic.adminToken(), Map.of("status", "COMPLETED", "expectedVersion", 2, "memo", "가상 메모"))
                .andExpect(status().isOk());
        // 2. 목록에는 이 병원 환자 둘만, 최근 예약일 순으로 나온다.
        JsonNode list = body(send(get("/api/v1/hospital/patients").param("keyword", prefix), clinic.adminToken(), null).andExpect(status().isOk()));
        assertThat(list.path("totalElements").asInt()).isEqualTo(2);
        assertThat(list.path("items")).extracting(item -> item.path("patientId").asText())
                .containsExactly(regular.id().toString(), fresh.id().toString());
        JsonNode first = list.path("items").get(0);
        assertThat(first.path("reservationCount").asLong()).isEqualTo(2);
        assertThat(first.path("isFirstVisit").asBoolean()).isFalse();
        assertThat(first.path("maskedPhoneNumber").asText()).isEqualTo("010-****-5678");
        assertThat(first.path("lastReservationAt").asText()).isEqualTo(at(date.plusDays(3), "10:00"));
        assertThat(first.has("email") || first.has("phoneNumber")).isFalse();
        assertThat(list.path("items").get(1).path("isFirstVisit").asBoolean()).isTrue();
        send(get("/api/v1/hospital/patients").param("keyword", prefix + " 신"), clinic.adminToken(), null)
                .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].patientId").value(fresh.id().toString()));
        send(get("/api/v1/hospital/patients").param("keyword", prefix + "%"), clinic.adminToken(), null).andExpect(jsonPath("$.totalElements").value(0));
        // 3. 이력은 이 병원 예약만 최근 순으로, 진료 메모와 날짜를 포함한다. 다른 병원 예약은 없다.
        JsonNode history = body(send(get("/api/v1/hospital/patients/" + regular.id() + "/reservations"), clinic.adminToken(), null).andExpect(status().isOk()));
        assertThat(history.path("patient").path("name").asText()).isEqualTo(prefix + " 단골");
        assertThat(history.path("totalElements").asInt()).isEqualTo(2);
        assertThat(history.path("items")).extracting(item -> item.path("date").asText()).containsExactly(date.plusDays(3).toString(), date.toString());
        assertThat(history.path("items").get(1).path("memo").asText()).isEqualTo("가상 메모");
        assertThat(history.path("items")).extracting(item -> item.path("reservationId").asText()).doesNotContain(foreign);
        // 4. 이 병원에 예약한 적 없는 환자는 404이고, 다른 병원에서 보면 단골의 이력은 다른 병원 1건뿐이며 메모가 없다.
        send(get("/api/v1/hospital/patients/" + elsewhere.id() + "/reservations"), clinic.adminToken(), null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        send(get("/api/v1/hospital/patients/" + UUID.randomUUID() + "/reservations"), clinic.adminToken(), null).andExpect(status().isNotFound());
        JsonNode otherView = body(send(get("/api/v1/hospital/patients/" + regular.id() + "/reservations"), other.adminToken(), null).andExpect(status().isOk()));
        assertThat(otherView.path("items")).extracting(item -> item.path("reservationId").asText()).containsExactly(foreign);
        assertThat(otherView.path("items").get(0).path("memo").isNull()).isTrue();
        assertThat(otherView.path("patient").path("isFirstVisit").asBoolean()).isTrue();
    }

    /** 잘못된 검색어·페이지는 400이고 환자·관리자는 이 경로를 쓰지 못한다. */
    @Test void validatesInputAndRestrictsAccess() throws Exception {
        Clinic clinic = clinic();
        for (var bad : List.of(Map.of("page", "-1"), Map.of("size", "0"), Map.of("size", "51"), Map.of("keyword", "가".repeat(101)))) {
            var request = get("/api/v1/hospital/patients");
            bad.forEach(request::param);
            send(request, clinic.adminToken(), null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        send(get("/api/v1/hospital/patients/invalid/reservations"), clinic.adminToken(), null).andExpect(status().isBadRequest());
        for (Role role : List.of(Role.PATIENT, Role.SYSTEM_ADMIN)) {
            send(get("/api/v1/hospital/patients"), account(role, "가상 사용자").token(), null).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/hospital/patients")).andExpect(status().isUnauthorized());
    }

    /** 관리자 회원 목록의 reservationCount는 모든 병원의 취소 제외 예약 수다. */
    @Test void fillsAdminReservationCount() throws Exception {
        Clinic clinic = clinic(), other = clinic(); String prefix = UUID.randomUUID().toString().substring(0, 8);
        Patient patient = account(Role.PATIENT, prefix + " 집계"), none = account(Role.PATIENT, prefix + " 없음");
        LocalDate date = today().plusDays(4);
        reserve(patient, clinic, date, "09:00");
        reserve(patient, other, date, "09:00");
        String cancelled = reserve(patient, clinic, date, "09:30");
        send(post("/api/v1/patient/reservations/" + cancelled + "/cancel"), patient.token(), Map.of("expectedVersion", 1)).andExpect(status().isOk());
        JsonNode result = body(send(get("/api/v1/admin/patients").param("keyword", prefix), account(Role.SYSTEM_ADMIN, "가상 관리자").token(), null)
                .andExpect(status().isOk()));
        Map<String, Long> counts = new HashMap<>();
        for (JsonNode item : result.path("items")) counts.put(item.path("id").asText(), item.path("reservationCount").asLong());
        assertThat(counts).containsEntry(patient.id().toString(), 2L).containsEntry(none.id().toString(), 0L);
    }
}
