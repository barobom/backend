package com.barobom.backend;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.*;
import com.fasterxml.jackson.databind.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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

/** 실제 MySQL·가입·승인·로그인을 거친 병원 담당자로 운영 일정 교체와 임시 휴무 추가·조회·삭제, 병원 간 분리를 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class HospitalScheduleIntegrationTest {
    private static final String SCHEDULE = "/api/v1/hospital/schedule";
    private static final String CLOSURES = "/api/v1/hospital/closures";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicLong BUSINESS = new AtomicLong(7000000000L);
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired PasswordEncoder passwords;

    /** 실제 신청·승인으로 만든 담당자 토큰과 소속 병원이다. */
    private record Member(String token, UUID hospitalId) { }

    /** 공개 관리자 가입 없이 테스트 DB에만 역할을 준비하고 로그인 토큰을 반환한다. */
    private String accountToken(Role role) throws Exception {
        var value = accounts.saveAndFlush(UserAccount.patient(UUID.randomUUID() + "@example.invalid", passwords.encode(PASSWORD),
                "가상 사용자", "01000000000", "v1", "v1", Instant.now()));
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

    /** 월~토 09:00–18:00, 일 휴무로 가입 신청을 제출하고 승인 여부에 따라 담당자 토큰을 반환한다. */
    private Member member(boolean approve) throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        var hours = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) hours.add(day == 7 ? Map.of("dayOfWeek", day, "closed", true)
                : Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:00"));
        var input = Map.of("account", Map.of("email", email, "password", PASSWORD, "name", "가상 담당자", "phoneNumber", "01000000000",
                "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1")),
                "hospital", Map.of("name", "가상 일정 병원", "departmentCode", "INTERNAL_MEDICINE", "latitude", 37.4765, "longitude", 126.9816, "businessRegistrationNumber", Long.toString(BUSINESS.incrementAndGet()),
                        "address", "가상 기본 주소", "phoneNumber", "02-000-0000"),
                "hospitalInfoAgreement", Map.of("agreed", true, "version", "v1"), "operatingHours", hours);
        JsonNode application = body(mvc.perform(post("/api/v1/hospital-applications").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(input))).andExpect(status().isCreated()));
        if (!approve) return new Member(login(email), null);
        JsonNode approved = body(mvc.perform(post("/api/v1/admin/hospital-applications/" + application.path("id").asText() + "/approve")
                .header("Authorization", "Bearer " + accountToken(Role.SYSTEM_ADMIN))).andExpect(status().isOk()));
        return new Member(login(email), UUID.fromString(approved.path("approvedHospitalId").asText()));
    }

    /** 인증 헤더를 붙인 요청을 수행한다. */
    private ResultActions call(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    /** JSON 본문 요청을 수행한다. */
    private ResultActions send(MockHttpServletRequestBuilder request, String token, Object input) throws Exception {
        return call(request.contentType(MediaType.APPLICATION_JSON).content(input instanceof String text ? text : json.writeValueAsString(input)), token);
    }

    /** 월~금 진료·점심, 토 오전, 일 휴무의 7개 요일 일정을 만든다. */
    private List<Map<String, Object>> week() {
        var weekly = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 5; day++) weekly.add(Map.of("dayOfWeek", day, "closed", false, "openTime", "09:00", "closeTime", "18:30",
                "breakStart", "13:00", "breakEnd", "14:00"));
        weekly.add(Map.of("dayOfWeek", 6, "closed", false, "openTime", "09:00", "closeTime", "13:00"));
        weekly.add(Map.of("dayOfWeek", 7, "closed", true));
        return weekly;
    }

    /** 병원 기준 시간대의 오늘이다. */
    private LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Seoul")); }

    /** 승인 시 복사된 일정을 조회하고 7개 요일 전체를 교체한 결과가 응답과 DB에 같은지 확인한다. */
    @Test void readsAndReplacesWholeWeek() throws Exception {
        Member member = member(true);
        // 1. 승인 시 복사된 신청 일정이 월요일부터 반환된다.
        JsonNode before = body(call(get(SCHEDULE), member.token()).andExpect(status().isOk()));
        assertThat(before.path("timezone").asText()).isEqualTo("Asia/Seoul");
        assertThat(before.path("slotMinutes").asInt()).isEqualTo(30);
        assertThat(before.path("weekly")).hasSize(7);
        assertThat(before.path("weekly").get(0).path("openTime").asText()).isEqualTo("09:00");
        assertThat(before.path("weekly").get(6).path("closed").asBoolean()).isTrue();
        // 2. 전체 교체 후 점심시간·토요일 단축 진료가 그대로 저장된다.
        JsonNode after = body(send(put(SCHEDULE), member.token(), Map.of("weekly", week())).andExpect(status().isOk()));
        assertThat(after.path("weekly").get(0).path("breakStart").asText()).isEqualTo("13:00");
        assertThat(after.path("weekly").get(0).path("closeTime").asText()).isEqualTo("18:30");
        assertThat(after.path("weekly").get(5).path("closeTime").asText()).isEqualTo("13:00");
        assertThat(after.path("weekly").get(5).path("breakStart").isNull()).isTrue();
        assertThat(body(call(get(SCHEDULE), member.token()).andExpect(status().isOk()))).isEqualTo(after);
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_operating_hours where hospital_id=?", Integer.class,
                member.hospitalId().toString())).isEqualTo(7);
        assertThat(jdbc.queryForObject("select time_format(break_start,'%H:%i') from barobom.hospital_operating_hours where hospital_id=? and day_of_week=1",
                String.class, member.hospitalId().toString())).isEqualTo("13:00");
    }

    /** 가입 신청과 같은 규칙을 어기는 일정은 400이며 기존 일정이 바뀌지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"missingDay", "duplicateDay", "lunchOutside", "closedWithTime", "openAfterClose", "badFormat", "halfLunch", "broken"})
    void rejectsInvalidWeekWithoutChangingSchedule(String kind) throws Exception {
        Member member = member(true);
        JsonNode before = body(call(get(SCHEDULE), member.token()));
        var weekly = new ArrayList<Map<String, Object>>(week());
        switch (kind) {
            case "missingDay" -> weekly.remove(6);
            case "duplicateDay" -> weekly.set(6, Map.of("dayOfWeek", 1, "closed", true));
            case "lunchOutside" -> weekly.set(0, Map.of("dayOfWeek", 1, "closed", false, "openTime", "09:00", "closeTime", "12:00", "breakStart", "13:00", "breakEnd", "14:00"));
            case "closedWithTime" -> weekly.set(6, Map.of("dayOfWeek", 7, "closed", true, "openTime", "09:00"));
            case "openAfterClose" -> weekly.set(0, Map.of("dayOfWeek", 1, "closed", false, "openTime", "18:00", "closeTime", "09:00"));
            case "badFormat" -> weekly.set(0, Map.of("dayOfWeek", 1, "closed", false, "openTime", "9:00", "closeTime", "18:00"));
            case "halfLunch" -> weekly.set(0, Map.of("dayOfWeek", 1, "closed", false, "openTime", "09:00", "closeTime", "18:00", "breakStart", "13:00"));
            default -> { }
        }
        Object input = kind.equals("broken") ? "{broken" : Map.of("weekly", weekly);
        send(put(SCHEDULE), member.token(), input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(body(call(get(SCHEDULE), member.token()))).isEqualTo(before);
    }

    /** 휴무 추가·중복 거부·지난 날짜 거부·기간 조회·삭제의 전체 흐름을 확인한다. */
    @Test void addsListsAndDeletesClosures() throws Exception {
        Member member = member(true);
        LocalDate today = today(), later = today.plusDays(10);
        // 1. 오늘과 이후 날짜는 추가할 수 있고 사유 앞뒤 공백은 제거된다. 작성자 ID는 응답하지 않는다.
        JsonNode first = body(send(post(CLOSURES), member.token(), Map.of("date", later.toString(), "reason", "  원장 학회  ")).andExpect(status().isCreated()));
        assertThat(first.path("reason").asText()).isEqualTo("원장 학회");
        assertThat(first.has("createdBy") || first.has("hospitalId")).isFalse();
        send(post(CLOSURES), member.token(), Map.of("date", today.toString())).andExpect(status().isCreated()).andExpect(jsonPath("$.reason").isEmpty());
        // 2. 같은 날짜는 409, 지난 날짜·사유 100자 초과·날짜 누락은 400이다.
        send(post(CLOSURES), member.token(), Map.of("date", later.toString())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLOSURE_ALREADY_EXISTS"));
        send(post(CLOSURES), member.token(), Map.of("date", today.minusDays(1).toString())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        send(post(CLOSURES), member.token(), Map.of("date", later.plusDays(1).toString(), "reason", "가".repeat(101))).andExpect(status().isBadRequest());
        send(post(CLOSURES), member.token(), Map.of("reason", "날짜 없음")).andExpect(status().isBadRequest());
        send(post(CLOSURES), member.token(), Map.of("date", "2026-13-01")).andExpect(status().isBadRequest());
        // 3. 기간 조회는 양 끝을 포함해 날짜순으로 반환한다.
        JsonNode list = body(call(get(CLOSURES).param("from", today.toString()).param("to", later.toString()), member.token()).andExpect(status().isOk()));
        assertThat(list.path("items")).hasSize(2);
        assertThat(list.path("items").get(0).path("date").asText()).isEqualTo(today.toString());
        assertThat(list.path("items").get(1).path("id").asText()).isEqualTo(first.path("id").asText());
        call(get(CLOSURES).param("from", today.plusDays(1).toString()).param("to", later.minusDays(1).toString()), member.token())
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        // 4. 삭제 후 같은 ID는 404이고 같은 날짜를 다시 지정할 수 있다.
        call(delete(CLOSURES + "/" + first.path("id").asText()), member.token()).andExpect(status().isNoContent());
        call(delete(CLOSURES + "/" + first.path("id").asText()), member.token()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CLOSURE_NOT_FOUND"));
        send(post(CLOSURES), member.token(), Map.of("date", later.toString())).andExpect(status().isCreated());
    }

    /** 조회 기간 누락·역전·초과·형식 오류와 잘못된 ID는 공통 400이다. */
    @Test void rejectsInvalidClosureQuery() throws Exception {
        Member member = member(true); LocalDate today = today();
        call(get(CLOSURES).param("from", today.toString()), member.token()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        call(get(CLOSURES).param("from", today.toString()).param("to", today.minusDays(1).toString()), member.token()).andExpect(status().isBadRequest());
        call(get(CLOSURES).param("from", today.toString()).param("to", today.plusDays(366).toString()), member.token()).andExpect(status().isBadRequest());
        call(get(CLOSURES).param("from", today.toString()).param("to", today.plusDays(365).toString()), member.token()).andExpect(status().isOk());
        call(get(CLOSURES).param("from", "20261201").param("to", today.toString()), member.token()).andExpect(status().isBadRequest());
        call(delete(CLOSURES + "/invalid"), member.token()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    /** 다른 병원의 휴무는 목록에 보이지 않고 삭제도 404이며 원래 병원의 휴무와 일정은 그대로다. */
    @Test void isolatesHospitals() throws Exception {
        Member owner = member(true), other = member(true);
        LocalDate date = today().plusDays(3);
        String id = body(send(post(CLOSURES), owner.token(), Map.of("date", date.toString())).andExpect(status().isCreated())).path("id").asText();
        call(get(CLOSURES).param("from", date.toString()).param("to", date.toString()), other.token())
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        call(delete(CLOSURES + "/" + id), other.token()).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CLOSURE_NOT_FOUND"));
        // 다른 병원도 같은 날짜를 따로 지정할 수 있다.
        send(post(CLOSURES), other.token(), Map.of("date", date.toString())).andExpect(status().isCreated());
        // 다른 병원의 일정 변경은 자기 병원에만 적용된다.
        JsonNode ownerSchedule = body(call(get(SCHEDULE), owner.token()));
        send(put(SCHEDULE), other.token(), Map.of("weekly", week())).andExpect(status().isOk());
        assertThat(body(call(get(SCHEDULE), owner.token()))).isEqualTo(ownerSchedule);
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_closures where id=?", Integer.class, id)).isEqualTo(1);
    }

    /** 같은 날짜를 동시에 추가하면 병원 행 잠금과 UNIQUE 제약으로 한 건만 저장된다. */
    @Test void serializesConcurrentClosureOfSameDate() throws Exception {
        Member member = member(true); LocalDate date = today().plusDays(5);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Callable<Integer> task = () -> { start.await();
                return send(post(CLOSURES), member.token(), Map.of("date", date.toString())).andReturn().getResponse().getStatus(); };
            var results = List.of(pool.submit(task), pool.submit(task));
            start.countDown();
            var statuses = new ArrayList<Integer>();
            for (var result : results) statuses.add(result.get(30, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally { pool.shutdownNow(); }
        assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_closures where hospital_id=? and closure_date=?", Integer.class,
                member.hospitalId().toString(), date)).isEqualTo(1);
    }

    /** 미로그인·환자·관리자·승인 전 병원은 일정·휴무 API를 쓰지 못한다. */
    @ParameterizedTest @ValueSource(strings = {"anonymous", "PATIENT", "SYSTEM_ADMIN", "pending"})
    void restrictsToApprovedHospitalAdmin(String role) throws Exception {
        String token = switch (role) {
            case "anonymous" -> null;
            case "pending" -> member(false).token();
            default -> accountToken(Role.valueOf(role));
        };
        var requests = List.<MockHttpServletRequestBuilder>of(get(SCHEDULE),
                put(SCHEDULE).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("weekly", week()))),
                get(CLOSURES).param("from", today().toString()).param("to", today().toString()),
                post(CLOSURES).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("date", today().toString()))),
                delete(CLOSURES + "/" + UUID.randomUUID()));
        for (var request : requests) {
            if (token != null) request.header("Authorization", "Bearer " + token);
            mvc.perform(request).andExpect(token == null ? status().isUnauthorized() : status().isForbidden());
        }
    }
}
