package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.barobom.backend.common.ApiError;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 실행 문서와 실제 DTO의 필드·자료형을 비교해 같은 이름의 모델이 섞이는 문제를 막는다. */
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class OpenApiContractIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    /** 관리자 상세와 병원 본인 조회가 서로 다른 담당자 모델을 사용해야 한다. */
    @Test void separatesAdminAndOwnApplicantSchemas() throws Exception {
        JsonNode document = document();
        JsonNode admin = responseSchema(document, "/api/v1/admin/hospital-applications/{id}", "get", "200");
        JsonNode own = responseSchema(document, "/api/v1/hospital-applications/me", "get", "200");
        JsonNode adminApplicant = resolve(document, admin).path("properties").path("applicant");
        JsonNode ownApplicant = resolve(document, own).path("properties").path("applicant");

        // 1. 같은 Applicant 이름으로 합쳐지지 않는지 실제 문서의 참조부터 확인한다.
        assertThat(adminApplicant.path("$ref").asText()).isNotEqualTo(ownApplicant.path("$ref").asText());
        assertThat(adminApplicant.path("$ref").asText()).isEqualTo("#/components/schemas/AdminHospitalApplicationApplicant");
        assertThat(ownApplicant.path("$ref").asText()).isEqualTo("#/components/schemas/HospitalApplicationApplicant");
        // 2. 관리자에게는 마스킹 필드만, 본인에게는 원본 필드만 문서화한다.
        JsonNode adminProperties = resolve(document, adminApplicant).path("properties");
        JsonNode ownProperties = resolve(document, ownApplicant).path("properties");
        assertThat(names(adminProperties)).containsExactlyInAnyOrder("id", "name", "email", "maskedPhoneNumber");
        assertThat(names(ownProperties)).containsExactlyInAnyOrder("id", "name", "email", "phoneNumber");
        assertThat(adminProperties.path("maskedPhoneNumber").path("example").asText()).isEqualTo("010-****-0000");
    }

    /** 모든 실행 API의 요청·성공·오류 응답을 실제 JSON 변환에 사용하는 타입과 비교한다. */
    @Test void matchesEveryControllerRequestAndResponseContract() throws Exception {
        JsonNode document = document();
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            var handler = entry.getValue();
            if (!handler.getBeanType().getPackageName().startsWith("com.barobom.backend")) continue;
            var declaredStatus = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), ResponseStatus.class);
            String success = Integer.toString(declaredStatus == null ? 200 : declaredStatus.code().value());
            for (String path : entry.getKey().getPatternValues()) {
                for (var method : entry.getKey().getMethodsCondition().getMethods()) {
                    String verb = method.name().toLowerCase(Locale.ROOT);
                    String location = method + " " + path;
                    JsonNode operation = document.path("paths").path(path).path(verb);
                    assertThat(operation.isMissingNode()).as(location + " 실행 문서 존재").isFalse();
                    // 1. 성공 응답은 컨트롤러의 실제 반환 타입과 중첩 필드까지 비교한다.
                    //    본문 없는 응답(void, 예: 204)은 문서에도 응답 모델이 없어야 한다.
                    if (handler.getMethod().getReturnType() == void.class) {
                        JsonNode declared = operation.path("responses").path(success);
                        assertThat(declared.isMissingNode()).as(location + " 성공 응답 " + success + " 존재").isFalse();
                        assertThat(declared.path("content").isMissingNode() || declared.path("content").isEmpty())
                                .as(location + " 본문 없는 응답").isTrue();
                    } else {
                        assertContract(document, responseSchema(document, path, verb, success),
                                json.constructType(handler.getMethod().getGenericReturnType()), false, location + " 응답");
                    }
                    // 2. 요청 본문은 Jackson이 입력받는 필드와 비교한다.
                    for (var parameter : handler.getMethodParameters()) {
                        if (parameter.hasParameterAnnotation(RequestBody.class)) {
                            assertContract(document, contentSchema(operation.path("requestBody")),
                                    json.constructType(parameter.getGenericParameterType()), true, location + " 요청");
                        }
                    }
                    // 3. 문서에 선언된 오류 응답이 성공 DTO를 잘못 참조하지 않는지 확인한다.
                    operation.path("responses").fields().forEachRemaining(response -> {
                        if (response.getKey().matches("[45][0-9]{2}")) {
                            assertContract(document, contentSchema(response.getValue()),
                                    json.constructType(ApiError.class), false, location + " 오류 " + response.getKey());
                        }
                    });
                }
            }
        }
    }

    /** 인증 없이 공개된 실행 OpenAPI 문서를 읽으며 응답 본문을 로그에 출력하지 않는다. */
    private JsonNode document() throws Exception {
        return json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    /** 지정한 API와 HTTP 상태에 연결된 응답 모델을 찾는다. */
    private JsonNode responseSchema(JsonNode document, String path, String method, String code) {
        return contentSchema(document.path("paths").path(path).path(method).path("responses").path(code));
    }

    /** 요청·응답의 미디어 타입에 연결된 모델을 찾는다. */
    private JsonNode contentSchema(JsonNode body) {
        var content = body.path("content").elements();
        assertThat(content.hasNext()).as("요청·응답 모델 존재").isTrue();
        return content.next().path("schema");
    }

    /** 모델 참조를 따라 실제 필드 정의를 가져온다. */
    private JsonNode resolve(JsonNode document, JsonNode schema) {
        if (!schema.has("$ref")) return schema;
        String reference = schema.path("$ref").asText();
        assertThat(reference).startsWith("#/components/schemas/");
        JsonNode resolved = document.at(reference.substring(1));
        assertThat(resolved.isMissingNode()).as(reference + " 참조 대상 존재").isFalse();
        return resolved;
    }

    /** 필드 이름만 모아 비밀번호·토큰 등 실제 값이 실패 메시지에 섞이지 않도록 한다. */
    private List<String> names(JsonNode properties) {
        List<String> result = new ArrayList<>();
        properties.fieldNames().forEachRemaining(result::add);
        return result;
    }

    /** 객체·목록·열거형을 재귀적으로 확인하며 nullable 표기도 허용한다. */
    private void assertContract(JsonNode document, JsonNode schema, JavaType type, boolean request, String location) {
        JsonNode model = resolve(document, schema);
        if (type.isCollectionLikeType()) {
            assertType(model, "array", location);
            assertContract(document, model.path("items"), type.getContentType(), request, location + "[]");
        } else if (type.isMapLikeType()) {
            assertType(model, "object", location);
            assertContract(document, model.path("additionalProperties"), type.getContentType(), request, location + " 값");
        } else if (type.isEnumType()) {
            assertType(model, "string", location);
            List<String> values = new ArrayList<>();
            model.path("enum").forEach(value -> values.add(value.asText()));
            assertThat(values).as(location + " 허용 값").containsExactlyInAnyOrderElementsOf(
                    Arrays.stream(type.getRawClass().getEnumConstants()).map(value -> ((Enum<?>) value).name()).toList());
        } else if (type.hasRawClass(String.class) || type.hasRawClass(UUID.class) || type.hasRawClass(Instant.class)) {
            assertType(model, "string", location);
            if (type.hasRawClass(UUID.class)) assertThat(model.path("format").asText()).as(location).isEqualTo("uuid");
            if (type.hasRawClass(Instant.class)) assertThat(model.path("format").asText()).as(location).isEqualTo("date-time");
        } else if (type.hasRawClass(java.time.OffsetDateTime.class)) {
            // 예약 시각은 +09:00 오프셋이 있는 ISO 8601 문자열이다.
            assertType(model, "string", location);
            assertThat(model.path("format").asText()).as(location).isEqualTo("date-time");
        } else if (type.hasRawClass(java.time.LocalDate.class)) {
            // 진료 날짜는 yyyy-MM-dd 문자열로 주고받는다.
            assertType(model, "string", location);
            assertThat(model.path("format").asText()).as(location).isEqualTo("date");
        } else if (type.hasRawClass(boolean.class) || type.hasRawClass(Boolean.class)) {
            assertType(model, "boolean", location);
        } else if (type.hasRawClass(int.class) || type.hasRawClass(Integer.class) || type.hasRawClass(long.class) || type.hasRawClass(Long.class)) {
            assertType(model, "integer", location);
        } else if (type.hasRawClass(double.class) || type.hasRawClass(Double.class) || type.hasRawClass(java.math.BigDecimal.class)) {
            // 좌표 같은 소수는 number로 주고받는다.
            assertType(model, "number", location);
        } else {
            assertType(model, "object", location);
            var description = request ? json.getDeserializationConfig().introspect(type) : json.getSerializationConfig().introspect(type);
            List<BeanPropertyDefinition> properties = description.findProperties().stream()
                    .filter(property -> request ? property.couldDeserialize() : property.couldSerialize()).toList();
            assertThat(names(model.path("properties"))).as(location + " JSON 필드")
                    .containsExactlyInAnyOrderElementsOf(properties.stream().map(BeanPropertyDefinition::getName).toList());
            for (var property : properties) {
                assertContract(document, model.path("properties").path(property.getName()), property.getPrimaryType(),
                        request, location + "." + property.getName());
            }
        }
    }

    /** OpenAPI의 단일 자료형과 null을 포함한 자료형 배열을 모두 확인한다. */
    private void assertType(JsonNode model, String expected, String location) {
        JsonNode declared = model.path("type");
        List<String> types = new ArrayList<>();
        if (declared.isArray()) declared.forEach(value -> types.add(value.asText()));
        else types.add(declared.asText());
        assertThat(types).as(location + " 자료형").contains(expected);
    }
}
