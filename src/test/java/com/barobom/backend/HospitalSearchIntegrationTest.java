package com.barobom.backend;

import static org.assertj.core.api.Assertions.*;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.*;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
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

/**
 * 실제 MySQL·가입·승인·로그인으로 환자의 지도 범위 병원 탐색과 병원 상세를 검증한다.
 * 테스트마다 다른 테스트의 병원과 겹치지 않는 먼 좌표 구역을 무작위로 골라 그 안의 병원만 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class HospitalSearchIntegrationTest {
    private static final String HOSPITALS = "/api/v1/hospitals";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final AtomicLong BUSINESS = new AtomicLong(9100000000L);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 위도 0.01도는 약 1,112m다. */
    private static final double STEP = 0.01;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountRepository accounts;
    @Autowired PasswordEncoder passwords;

    /** 승인된 병원과 담당자 토큰이다. */
    private record Clinic(UUID id, String adminToken) { }

    /**
     * 테스트 전용 0.1도 × 0.1도 구역의 남서쪽 모서리다. 위도 -60~-50, 경도 -170~-160(남태평양)을 격자로 나눠 하나를 고른다.
     * 다른 테스트 클래스의 병원은 이 범위에 없고, 같은 클래스의 테스트끼리는 다른 칸을 쓴다.
     */
    private record Area(double lat, double lng) {
        static Area random() {
            var random = ThreadLocalRandom.current();
            return new Area(-60 + random.nextInt(0, 100) * 0.1, -170 + random.nextInt(0, 100) * 0.1);
        }
    }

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

    /** 매일 00:00–23:59 진료(점심 없음)인 병원을 가입·승인한다. */
    private Clinic clinic(String name, String department, double latitude, double longitude) throws Exception {
        var hours = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) hours.add(Map.of("dayOfWeek", day, "closed", false, "openTime", "00:00", "closeTime", "23:59"));
        return clinic(name, department, latitude, longitude, hours);
    }

    /** 지정한 운영 일정으로 병원을 가입·승인한다. */
    private Clinic clinic(String name, String department, double latitude, double longitude, List<Map<String, Object>> hours) throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        var input = Map.of("account", Map.of("email", email, "password", PASSWORD, "name", "가상 담당자", "phoneNumber", "01000000000",
                "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1")),
                "hospital", Map.of("name", name, "departmentCode", department, "latitude", latitude, "longitude", longitude,
                        "businessRegistrationNumber", Long.toString(BUSINESS.incrementAndGet()),
                        "address", "가상 기본 주소", "addressDetail", "가상 2층", "phoneNumber", "02-000-0000"),
                "hospitalInfoAgreement", Map.of("agreed", true, "version", "v1"), "operatingHours", hours);
        JsonNode application = body(mvc.perform(post("/api/v1/hospital-applications").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(input))).andExpect(status().isCreated()));
        JsonNode approved = body(mvc.perform(post("/api/v1/admin/hospital-applications/" + application.path("id").asText() + "/approve")
                .header("Authorization", "Bearer " + accountToken(Role.SYSTEM_ADMIN))).andExpect(status().isOk()));
        return new Clinic(UUID.fromString(approved.path("approvedHospitalId").asText()), login(email));
    }

    /** 인증 헤더를 붙인 요청을 수행한다. */
    private ResultActions send(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    /** 구역 전체(0.1도 × 0.1도)를 지도 범위로 하는 탐색 요청이다. */
    private MockHttpServletRequestBuilder searchIn(Area area) {
        return get(HOSPITALS).param("south", Double.toString(area.lat())).param("north", Double.toString(area.lat() + 0.1))
                .param("west", Double.toString(area.lng())).param("east", Double.toString(area.lng() + 0.1));
    }

    /** 목록의 병원 ID를 순서대로 꺼낸다. */
    private List<String> ids(JsonNode page) {
        var result = new ArrayList<String>();
        page.path("items").forEach(item -> result.add(item.path("id").asText()));
        return result;
    }

    /** 범위 안 병원만 가까운 순으로 오고, 거리·도보 분·진료 상태가 채워진다. */
    @Test void searchesInsideBoundsSortedByDistance() throws Exception {
        Area area = Area.random(); String patient = accountToken(Role.PATIENT);
        double lat = area.lat() + 0.05, lng = area.lng() + 0.05;
        Clinic near = clinic("가상 가까운 내과", "INTERNAL_MEDICINE", lat, lng);
        Clinic far = clinic("가상 먼 내과", "INTERNAL_MEDICINE", lat + 0.5 * STEP, lng);
        Clinic outside = clinic("가상 범위 밖 내과", "INTERNAL_MEDICINE", area.lat() - 15, lng);
        // 1. 기준 위치가 있으면 가까운 순이고 범위 밖 병원은 빠진다.
        JsonNode page = body(send(searchIn(area).param("centerLat", Double.toString(lat)).param("centerLng", Double.toString(lng)), patient)
                .andExpect(status().isOk()));
        assertThat(ids(page)).containsExactly(near.id().toString(), far.id().toString()).doesNotContain(outside.id().toString());
        assertThat(page.path("pageInfo").path("hasNext").asBoolean()).isFalse();
        assertThat(page.path("pageInfo").path("nextCursor").isNull()).isTrue();
        // 2. 0.005도 위쪽 병원은 약 556m이고 도보 분은 556 ÷ 67을 올린 9분이다.
        JsonNode first = page.path("items").get(0), second = page.path("items").get(1);
        assertThat(first.path("distanceMeters").asInt()).isZero();
        assertThat(first.path("walkMinutes").asInt()).isZero();
        assertThat(second.path("distanceMeters").asInt()).isBetween(550, 560);
        assertThat(second.path("walkMinutes").asInt()).isEqualTo(9);
        // 3. 화면에 필요한 필드만 오고 사업자등록번호·상태 정보는 없다.
        assertThat(first.path("name").asText()).isEqualTo("가상 가까운 내과");
        assertThat(first.path("departmentCode").asText()).isEqualTo("INTERNAL_MEDICINE");
        assertThat(first.path("address").asText()).isEqualTo("가상 기본 주소");
        assertThat(first.path("addressDetail").asText()).isEqualTo("가상 2층");
        // 가입 시 하이픈을 제거해 숫자만 저장하므로 "02-000-0000"은 "020000000"으로 온다.
        assertThat(first.path("phoneNumber").asText()).isEqualTo("020000000");
        assertThat(first.path("latitude").asDouble()).isCloseTo(lat, within(1e-7));
        assertThat(first.has("businessRegistrationNumber")).isFalse();
        assertThat(first.has("status")).isFalse();
        // 4. 매일 진료하는 병원은 14일 안에 예약 가능한 칸이 있다.
        assertThat(first.path("earliestAvailableAt").asText()).endsWith("+09:00");
    }

    /** 진료과·병원명 검색어로 거르고, 기준 위치가 없으면 이름순이며 거리는 null이다. */
    @Test void filtersByDepartmentAndKeyword() throws Exception {
        Area area = Area.random(); String patient = accountToken(Role.PATIENT);
        Clinic internalB = clinic("가상 나 내과", "INTERNAL_MEDICINE", area.lat() + 0.01, area.lng() + 0.01);
        Clinic internalA = clinic("가상 가 내과", "INTERNAL_MEDICINE", area.lat() + 0.02, area.lng() + 0.02);
        Clinic dental = clinic("가상 하 100% 치과", "DENTISTRY", area.lat() + 0.03, area.lng() + 0.03);
        // 1. 진료과 조건이 없으면 이름순이다.
        JsonNode all = body(send(searchIn(area), patient).andExpect(status().isOk()));
        assertThat(ids(all)).containsExactly(internalA.id().toString(), internalB.id().toString(), dental.id().toString());
        assertThat(all.path("items").get(0).path("distanceMeters").isNull()).isTrue();
        assertThat(all.path("items").get(0).path("walkMinutes").isNull()).isTrue();
        // 2. 진료과 조건으로 거른다.
        assertThat(ids(body(send(searchIn(area).param("departmentCode", "DENTISTRY"), patient).andExpect(status().isOk()))))
                .containsExactly(dental.id().toString());
        // 3. 검색어의 %는 일반 글자로 취급하고 앞뒤 공백은 무시한다.
        assertThat(ids(body(send(searchIn(area).param("keyword", " 100% "), patient).andExpect(status().isOk()))))
                .containsExactly(dental.id().toString());
        assertThat(ids(body(send(searchIn(area).param("keyword", "%"), patient).andExpect(status().isOk()))))
                .containsExactly(dental.id().toString());
        assertThat(ids(body(send(searchIn(area).param("keyword", "내과").param("departmentCode", "DENTISTRY"), patient)
                .andExpect(status().isOk())))).isEmpty();
    }

    /** limit을 넘으면 nextCursor로 다음 페이지를 읽고, 마지막 페이지는 hasNext=false다. */
    @Test void pagesWithCursor() throws Exception {
        Area area = Area.random(); String patient = accountToken(Role.PATIENT);
        var expected = new ArrayList<String>();
        for (int i = 0; i < 3; i++) expected.add(clinic("가상 페이지 병원 " + i, "ENT", area.lat() + 0.01 * (i + 1), area.lng() + 0.01).id().toString());
        JsonNode first = body(send(searchIn(area).param("limit", "2"), patient).andExpect(status().isOk()));
        assertThat(ids(first)).containsExactlyElementsOf(expected.subList(0, 2));
        assertThat(first.path("pageInfo").path("hasNext").asBoolean()).isTrue();
        String cursor = first.path("pageInfo").path("nextCursor").asText();
        JsonNode second = body(send(searchIn(area).param("limit", "2").param("cursor", cursor), patient).andExpect(status().isOk()));
        assertThat(ids(second)).containsExactlyElementsOf(expected.subList(2, 3));
        assertThat(second.path("pageInfo").path("hasNext").asBoolean()).isFalse();
        assertThat(second.path("pageInfo").path("nextCursor").isNull()).isTrue();
    }

    /** 이용 정지된 병원은 탐색에서 빠지고 상세는 404다. 해제하면 다시 보인다. */
    @Test void hidesSuspendedHospital() throws Exception {
        Area area = Area.random(); String patient = accountToken(Role.PATIENT); String admin = accountToken(Role.SYSTEM_ADMIN);
        Clinic clinic = clinic("가상 정지 병원", "PEDIATRICS", area.lat() + 0.01, area.lng() + 0.01);
        send(patch("/api/v1/admin/hospitals/" + clinic.id() + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"SUSPENDED\"}"), admin).andExpect(status().isOk());
        assertThat(ids(body(send(searchIn(area), patient).andExpect(status().isOk())))).isEmpty();
        send(get(HOSPITALS + "/" + clinic.id()), patient).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("HOSPITAL_NOT_FOUND"));
        send(patch("/api/v1/admin/hospitals/" + clinic.id() + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\"}"), admin).andExpect(status().isOk());
        assertThat(ids(body(send(searchIn(area), patient).andExpect(status().isOk())))).containsExactly(clinic.id().toString());
        send(get(HOSPITALS + "/" + clinic.id()), patient).andExpect(status().isOk());
    }

    /** 상세는 요일 일정 7개·진료 상태·거리를 주고, 임시 휴무와 예약이 진료 중 여부와 가장 빠른 예약에 반영된다. */
    @Test void showsDetailWithScheduleAndAvailability() throws Exception {
        // 늦은 밤에는 다음 칸이 날짜 경계를 넘어 +30분 비교가 성립하지 않으므로 건너뛴다.
        assumeThat(LocalTime.now(SEOUL)).isBefore(LocalTime.of(22, 0));
        Area area = Area.random(); String patient = accountToken(Role.PATIENT);
        double lat = area.lat() + 0.05, lng = area.lng() + 0.05;
        Clinic clinic = clinic("가상 상세 병원", "ORTHOPEDICS", lat, lng);
        String path = HOSPITALS + "/" + clinic.id();
        // 1. 기본 정보·요일 일정 7개·진료 중 여부와 기준 위치 거리를 준다.
        JsonNode detail = body(send(get(path).param("centerLat", Double.toString(lat + 0.5 * STEP)).param("centerLng", Double.toString(lng)), patient)
                .andExpect(status().isOk()));
        assertThat(detail.path("id").asText()).isEqualTo(clinic.id().toString());
        assertThat(detail.path("timezone").asText()).isEqualTo("Asia/Seoul");
        assertThat(detail.path("slotMinutes").asInt()).isEqualTo(30);
        assertThat(detail.path("weekly")).hasSize(7);
        assertThat(detail.path("weekly").get(0).path("openTime").asText()).isEqualTo("00:00");
        assertThat(detail.path("isOpenNow").asBoolean()).isTrue();
        assertThat(detail.path("distanceMeters").asInt()).isBetween(550, 560);
        assertThat(detail.has("businessRegistrationNumber")).isFalse();
        // 2. 가장 빠른 칸을 예약하면 다음 칸이 가장 빠른 예약이 된다.
        String earliest = detail.path("earliestAvailableAt").asText();
        send(post("/api/v1/patient/reservations").header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("hospitalId", clinic.id(), "startsAt", earliest))), patient).andExpect(status().isCreated());
        String next = body(send(get(path), patient).andExpect(status().isOk())).path("earliestAvailableAt").asText();
        assertThat(OffsetDateTime.parse(next)).isEqualTo(OffsetDateTime.parse(earliest).plusMinutes(30));
        // 3. 오늘 임시 휴무면 진료 중이 아니고 가장 빠른 예약은 내일 이후다. 예약이 없는 다른 병원으로 확인한다.
        Clinic resting = clinic("가상 임시 휴무 병원", "ORTHOPEDICS", lat + STEP, lng);
        send(post("/api/v1/hospital/closures").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("date", LocalDate.now(SEOUL).toString()))), resting.adminToken())
                .andExpect(status().is2xxSuccessful());
        JsonNode closed = body(send(get(HOSPITALS + "/" + resting.id()), patient).andExpect(status().isOk()));
        assertThat(closed.path("isOpenNow").asBoolean()).isFalse();
        assertThat(OffsetDateTime.parse(closed.path("earliestAvailableAt").asText()).toLocalDate()).isAfter(LocalDate.now(SEOUL));
        // 4. 기준 위치가 없으면 거리는 null이다.
        assertThat(closed.path("distanceMeters").isNull()).isTrue();
    }

    /** 모든 요일이 정기 휴무면 진료 중이 아니고 가장 빠른 예약도 없다. */
    @Test void closedEveryDayHasNoEarliestSlot() throws Exception {
        Area area = Area.random(); String patient = accountToken(Role.PATIENT);
        var hours = new ArrayList<Map<String, Object>>();
        for (int day = 1; day <= 7; day++) hours.add(Map.of("dayOfWeek", day, "closed", true));
        Clinic clinic = clinic("가상 휴무 병원", "UROLOGY", area.lat() + 0.01, area.lng() + 0.01, hours);
        JsonNode item = body(send(searchIn(area), patient).andExpect(status().isOk())).path("items").get(0);
        assertThat(item.path("id").asText()).isEqualTo(clinic.id().toString());
        assertThat(item.path("isOpenNow").asBoolean()).isFalse();
        assertThat(item.path("earliestAvailableAt").isNull()).isTrue();
    }

    /** 범위 역전·누락, 기준 위치 한쪽만, 잘못된 진료과·limit·cursor는 400이고 없는 병원은 404다. */
    @Test void rejectsInvalidInput() throws Exception {
        String patient = accountToken(Role.PATIENT);
        var bad = List.of(
                get(HOSPITALS).param("south", "37.5").param("north", "37.4").param("west", "126.9").param("east", "127.0"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "127.0").param("east", "126.9"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9"),
                get(HOSPITALS).param("south", "-91").param("north", "37.5").param("west", "126.9").param("east", "127.0"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9").param("east", "127.0").param("centerLat", "37.45"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9").param("east", "127.0").param("departmentCode", "UNKNOWN"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9").param("east", "127.0").param("limit", "0"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9").param("east", "127.0").param("limit", "101"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9").param("east", "127.0").param("cursor", "abc"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9").param("east", "127.0").param("cursor", "-1"),
                get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9").param("east", "127.0").param("keyword", "가".repeat(101)),
                get(HOSPITALS + "/" + UUID.randomUUID()).param("centerLng", "126.9"),
                get(HOSPITALS + "/not-a-uuid"));
        for (var request : bad) send(request, patient).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        send(get(HOSPITALS + "/" + UUID.randomUUID()), patient).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("HOSPITAL_NOT_FOUND"));
    }

    /** 서울 부근 지도 범위의 탐색 요청이다. 요청 객체에 헤더가 누적되지 않도록 매번 새로 만든다. */
    private MockHttpServletRequestBuilder search() {
        return get(HOSPITALS).param("south", "37.4").param("north", "37.5").param("west", "126.9").param("east", "127.0");
    }

    /** 병원 담당자·관리자는 403, 토큰이 없으면 401이다. */
    @Test void allowsPatientsOnly() throws Exception {
        Clinic clinic = clinic("가상 권한 병원", "NEUROLOGY", -45.0, -150.0);
        for (String token : List.of(clinic.adminToken(), accountToken(Role.SYSTEM_ADMIN))) {
            send(search(), token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            send(get(HOSPITALS + "/" + clinic.id()), token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(search()).andExpect(status().isUnauthorized());
        mvc.perform(get(HOSPITALS + "/" + clinic.id())).andExpect(status().isUnauthorized());
    }
}
