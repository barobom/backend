package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 실제 보안 필터를 거쳐 예약 생성의 CORS 헤더 허용과 기존 접근 제한을 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class CorsIntegrationTest {
    private static final String PATH = "/api/v1/patient/reservations";
    private static final String ORIGIN = "http://localhost:5173";
    @Autowired MockMvc mvc;

    /** 헤더 대소문자와 관계없이 브라우저가 예약 생성에 필요한 헤더를 보낼 수 있다. */
    @ParameterizedTest
    @ValueSource(strings = {"Idempotency-Key", "idempotency-key", "IDEMPOTENCY-KEY"})
    void allowsRequiredReservationHeaders(String idempotencyHeader) throws Exception {
        // 1. 브라우저가 실제 예약 요청 전에 보내는 OPTIONS 요청을 재현한다.
        var response = mvc.perform(options(PATH).header(HttpHeaders.ORIGIN, ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                                "Authorization,Content-Type,X-Request-ID," + idempotencyHeader))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN))
                .andReturn().getResponse();

        // 2. HTTP 200이어도 필수 헤더가 빠지면 브라우저가 차단하므로 목록까지 검사한다.
        String allowed = response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS);
        assertThat(allowed).isNotBlank();
        assertThat(Arrays.stream(allowed.split(",")).map(String::trim)
                .map(name -> name.toLowerCase(Locale.ROOT)).toList())
                .contains("authorization", "content-type", "x-request-id", "idempotency-key");
    }

    /** 필요한 헤더를 보내더라도 등록하지 않은 프론트 주소는 허용하지 않는다. */
    @Test void rejectsUnconfiguredOrigin() throws Exception {
        mvc.perform(options(PATH).header(HttpHeaders.ORIGIN, "https://untrusted.example.invalid")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Idempotency-Key"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    /** 허용 목록에 추가하지 않은 다른 사용자 정의 헤더는 계속 거절한다. */
    @Test void rejectsUnconfiguredHeader() throws Exception {
        mvc.perform(options(PATH).header(HttpHeaders.ORIGIN, ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "X-Unsupported-Header"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS));
    }

    /** CORS를 통과해도 로그인하지 않은 환자는 예약을 생성할 수 없다. */
    @Test void stillRequiresAuthenticationForReservation() throws Exception {
        mvc.perform(post(PATH).header(HttpHeaders.ORIGIN, ORIGIN)
                        .header("Idempotency-Key", "cors-regression-test")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
