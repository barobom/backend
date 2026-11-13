package com.barobom.backend.security;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.core.providers.ObjectMapperProvider;
import org.springdoc.webmvc.ui.SwaggerIndexPageTransformer;
import org.springdoc.webmvc.ui.SwaggerWelcomeCommon;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.resource.ResourceTransformerChain;
import org.springframework.web.servlet.resource.TransformedResource;

/** 기본 Swagger 초기화·인증 설정은 유지하고 화면에만 한글화 스크립트를 연결한다. */
@Component
public class KoreanSwaggerIndexTransformer extends SwaggerIndexPageTransformer {
    private static final String SCRIPT = "../docs/swagger-ui-ko.js";

    /** 현재 springdoc 버전의 기본 화면 변환 기능을 연결한다. */
    public KoreanSwaggerIndexTransformer(SwaggerUiConfigProperties config, SwaggerUiOAuthProperties oauth,
            SwaggerWelcomeCommon welcome, ObjectMapperProvider mapper) {
        super(config, oauth, welcome, mapper);
    }

    /** Swagger HTML에 한글 문서 제목과 한글화 파일을 추가하며 API·번들 내용은 바꾸지 않는다. */
    @Override
    public Resource transform(HttpServletRequest request, Resource resource, ResourceTransformerChain chain) throws IOException {
        // 1. 문서 URL·인증 등 기본 springdoc 변환을 먼저 적용한다.
        Resource transformed = super.transform(request, resource, chain);
        if (!"index.html".equals(resource.getFilename())) return transformed;
        // 2. 화면 언어·제목만 바꾸고 스크립트가 중복 삽입되지 않도록 한다.
        String html = new String(transformed.getContentAsByteArray(), StandardCharsets.UTF_8)
                .replace("<html lang=\"en\">", "<html lang=\"ko\">")
                .replace("<title>Swagger UI</title>", "<title>바로봄 API 문서</title>");
        if (!html.contains(SCRIPT)) html = html.replace("</head>",
                "<script src=\"" + SCRIPT + "\" charset=\"UTF-8\"></script>\n</head>");
        return new TransformedResource(transformed, html.getBytes(StandardCharsets.UTF_8));
    }
}
