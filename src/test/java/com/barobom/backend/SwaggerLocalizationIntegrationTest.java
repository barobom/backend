package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 공개 Swagger 화면에 한글화 파일이 연결되고 기본 문서·인증 설정은 유지되는지 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class SwaggerLocalizationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    /** 실제 화면 변환과 공개 스크립트 전달을 확인하며 캐시 재요청에도 중복 삽입되지 않게 한다. */
    @Test void servesKoreanScreenAndScriptWithoutAuthentication() throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            String html = mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(html).contains("<html lang=\"ko\">", "바로봄 API 문서", "swagger-ui-bundle.js", "swagger-initializer.js");
            assertThat(html.split("docs/swagger-ui-ko.js", -1)).hasSize(2);
        }
        mvc.perform(get("/docs/swagger-ui-ko.js")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/javascript"));
        // 스크립트 공개는 GET에만 적용하고 다른 회원 API의 인증을 풀지 않는다.
        mvc.perform(post("/docs/swagger-ui-ko.js")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    }

    /** 기본 초기화 파일·문서 선택·Bearer 계약을 유지해 기존 Swagger 호출이 계속 동작하게 한다. */
    @Test void preservesSpringdocInitializationAndBearerContract() throws Exception {
        String initializer = mvc.perform(get("/swagger-ui/swagger-initializer.js")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(initializer).contains("SwaggerUIBundle", "SwaggerUIBundle.plugins.DownloadUrl", "/v3/api-docs/swagger-config");
        var config = json.readTree(mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(config.path("urls.primaryName").asText()).isEqualTo("현재 실행 API");
        var document = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        var bearer = document.path("components").path("securitySchemes").path("bearerAuth");
        assertThat(bearer.path("type").asText()).isEqualTo("http");
        assertThat(bearer.path("scheme").asText()).isEqualTo("bearer");
        assertThat(document.path("paths").has("/docs/swagger-ui-ko.js")).isFalse();
    }
}
