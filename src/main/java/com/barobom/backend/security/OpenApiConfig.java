package com.barobom.backend.security;

import io.swagger.v3.oas.models.*;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.*;
import org.springframework.context.annotation.*;

/** Documents the shared bearer format without publishing credentials or example access tokens. */
@Configuration
public class OpenApiConfig {
    @Bean OpenAPI openApi() {
        return new OpenAPI().info(new Info().title("바로봄 API").version("v1")
                .description("서버 기반·환자 자체 회원가입/로그인. 병원 승인·예약 업무 API는 후속 범위입니다."))
                .components(new Components().addSecuritySchemes("bearerAuth",
                    new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }
}
