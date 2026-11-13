package com.barobom.backend.security;

import io.swagger.v3.oas.models.*;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.*;
import org.springframework.context.annotation.*;

/** 실행 API 설명과 공통 Bearer 인증 형식을 제공하며 실제 인증 값은 포함하지 않는다. */
@Configuration
public class OpenApiConfig {
    /** Swagger의 기본 설명과 토큰 입력 방식을 구성한다. */
    @Bean OpenAPI openApi() {
        return new OpenAPI().info(new Info().title("바로봄 API").version("v1")
                .description("환자 회원가입·병원 가입 신청·본인 조회·관리자 승인과 공통 로그인·접근 권한을 제공합니다. 관리자 병원·환자 검색과 이용 정지·해제를 제공합니다. 예약 업무 API는 후속 범위입니다."))
                .components(new Components().addSecuritySchemes("bearerAuth",
                    new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")
                        .description("로그인 API가 반환한 accessToken만 입력합니다. Bearer 접두사는 자동으로 붙습니다.")));
    }
}
