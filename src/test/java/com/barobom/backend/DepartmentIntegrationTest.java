package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 공개 진료과 목록의 한글명·인증 경계·CORS와 가입 Swagger의 일치를 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class DepartmentIntegrationTest {
    private static final String PATH = "/api/v1/departments";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    /** 로그인 없이 정확한 코드·한글명 10쌍을 배열로 받아 가입 화면에 표시할 수 있다. */
    @Test void returnsTenDepartmentsWithoutAuthentication() throws Exception {
        var response = mvc.perform(get(PATH)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsByteArray();
        var expected = List.of(
                Map.of("code", "INTERNAL_MEDICINE", "name", "내과"),
                Map.of("code", "PEDIATRICS", "name", "소아청소년과"),
                Map.of("code", "ENT", "name", "이비인후과"),
                Map.of("code", "DERMATOLOGY", "name", "피부과"),
                Map.of("code", "ORTHOPEDICS", "name", "정형외과"),
                Map.of("code", "FAMILY_MEDICINE", "name", "가정의학과"),
                Map.of("code", "OPHTHALMOLOGY", "name", "안과"),
                Map.of("code", "DENTISTRY", "name", "치과"),
                Map.of("code", "NEUROLOGY", "name", "신경과"),
                Map.of("code", "UROLOGY", "name", "비뇨의학과"));
        assertThat(json.readTree(response)).isEqualTo(json.valueToTree(expected));
    }

    /** 공개 조회는 GET만 허용하며 다른 메서드의 인증을 함께 해제하지 않는다. */
    @ParameterizedTest @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void doesNotMakeOtherMethodsPublic(String method) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), PATH)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 허용된 프론트 출처는 로그인 없이 진료과를 조회할 수 있다. */
    @Test void allowsConfiguredFrontendOrigin() throws Exception {
        mvc.perform(get(PATH).header("Origin", "http://localhost:5173")).andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }

    /** 공개 API여도 등록하지 않은 프론트 출처의 CORS 요청은 거절한다. */
    @Test void rejectsUnconfiguredFrontendOrigin() throws Exception {
        mvc.perform(get(PATH).header("Origin", "https://untrusted.example.invalid"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    /** Swagger의 응답은 배열이며 조회 코드와 가입 허용 코드가 같은 10개여야 한다. */
    @Test void documentsPublicArrayAndSameSignupEnum() throws Exception {
        var document = json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        // 1. 공개 GET에는 인증·입력 조건이 없고 성공 응답은 진료과 항목의 배열이다.
        var operation = document.path("paths").path(PATH).path("get");
        assertThat(operation.path("summary").asText()).isEqualTo("진료과 목록 조회");
        assertThat(operation.path("tags")).anyMatch(tag -> tag.asText().equals("department-controller"));
        assertThat(document.path("security").isMissingNode() || document.path("security").isEmpty()).isTrue();
        assertThat(operation.path("security").isMissingNode() || operation.path("security").isEmpty()).isTrue();
        assertThat(operation.path("requestBody").isMissingNode()).isTrue();
        assertThat(operation.path("parameters").isMissingNode() || operation.path("parameters").isEmpty()).isTrue();
        var content = operation.path("responses").path("200").path("content").elements();
        assertThat(content.hasNext()).isTrue();
        var response = content.next().path("schema");
        assertThat(response.path("type").asText()).isEqualTo("array");
        assertThat(response.path("items").path("$ref").asText()).isEqualTo("#/components/schemas/DepartmentOption");
        // 2. 코드·한글명만 노출하고 코드의 허용 목록은 가입 모델과 정확히 일치한다.
        var option = resolve(document, response.path("items"));
        assertThat(option.path("properties").size()).isEqualTo(2);
        assertThat(option.path("required")).anyMatch(field -> field.asText().equals("code"));
        assertThat(option.path("required")).anyMatch(field -> field.asText().equals("name"));
        assertThat(option.path("properties").path("name").path("type").asText()).isEqualTo("string");
        var code = resolve(document, option.path("properties").path("code"));
        var signup = resolve(document, document.path("components").path("schemas")
                .path("HospitalSignupInput").path("properties").path("departmentCode"));
        assertThat(code.path("type").asText()).isEqualTo("string");
        assertThat(code.path("enum").size()).isEqualTo(10);
        assertThat(code.path("enum")).isEqualTo(signup.path("enum"));
    }

    /** Swagger 모델이 참조 형식이면 실제 정의를 찾아 비교한다. */
    private JsonNode resolve(JsonNode document, JsonNode schema) {
        return schema.has("$ref") ? document.at(schema.path("$ref").asText().substring(1)) : schema;
    }
}
