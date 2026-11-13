package com.barobom.backend;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.barobom.backend.auth.AccountProfileService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.CannotCreateTransactionException;

/** 인증 중 DB 장애가 잘못된 토큰으로 안내되지 않고 복구 후 기존 토큰을 사용할 수 있는지 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class AuthenticationAvailabilityIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    // 장애 구간의 프로필 조회만 실패시키며 계정 생성·로그인과 복구 후 조회는 실제 코드를 사용한다.
    @MockitoSpyBean AccountProfileService profiles;

    /** 실제 환자 가입·로그인 API로 검증에 사용할 토큰을 메모리에 준비한다. */
    private String token() throws Exception {
        String email = UUID.randomUUID() + "@example.invalid", password = UUID.randomUUID().toString();
        Map<String, Object> signup = Map.of("email", email, "password", password, "name", "가상 장애 검증 회원",
                "phoneNumber", "01000000000", "agreements", Map.of("termsAgreed", true, "termsVersion", "v1", "privacyAgreed", true, "privacyVersion", "v1"));
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(signup)))
                .andExpect(status().isCreated());
        byte[] result = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(result).path("accessToken").asText();
    }

    /** 조회 실패와 트랜잭션 시작 실패를 503으로 구분하고 복구 후 같은 토큰으로 조회한다. */
    @ParameterizedTest @ValueSource(strings = {"database", "transaction"})
    void distinguishesAuthenticationOutageAndRecoversWithSameToken(String failureKind) throws Exception {
        // 1. 정상 토큰을 발급한 뒤 현재 계정 조회에만 제어된 장애를 준비한다.
        String token = token();
        RuntimeException failure = failureKind.equals("database")
                ? new DataAccessResourceFailureException("controlled database unavailability")
                : new CannotCreateTransactionException("controlled transaction unavailability");
        doThrow(failure).when(profiles).findBySubject(anyString());
        try {
            // 2. 공개 API는 유지하고, 정상 토큰의 DB 장애는 재로그인 요구 없이 503으로 안내한다.
            mvc.perform(get("/api/v1/auth/signup-policy")).andExpect(status().isOk());
            mvc.perform(get("/api/v1/hospital-applications/policy")).andExpect(status().isOk());
            mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token).header("X-Request-ID", "AUTH-AVAILABILITY-CHECK"))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AUTHENTICATION_UNAVAILABLE"))
                    .andExpect(jsonPath("$.requestId").value("AUTH-AVAILABILITY-CHECK"))
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(header().doesNotExist("WWW-Authenticate"));
            mvc.perform(get("/api/v1/hospital-applications/me").header("Authorization", "Bearer " + token))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AUTHENTICATION_UNAVAILABLE"));
        } finally { reset(profiles); }
        // 3. 장애만 해제하면 새 로그인 없이 같은 토큰으로 현재 계정 정보를 읽는다.
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("PATIENT"));
    }
}
