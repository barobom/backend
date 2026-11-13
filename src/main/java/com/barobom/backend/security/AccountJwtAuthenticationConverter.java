package com.barobom.backend.security;

import com.barobom.backend.auth.*;
import java.util.List;
import org.springframework.core.convert.converter.Converter;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.BearerTokenErrors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/** 토큰에 적힌 과거 권한 대신 DB의 현재 계정·승인 정보로 요청 권한을 결정한다. */
@Component
public class AccountJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    private final AccountProfileService profiles;

    /** 현재 계정과 병원 승인 상태 조회 기능을 연결한다. */
    public AccountJwtAuthenticationConverter(AccountProfileService profiles) { this.profiles = profiles; }

    /** 현재 계정이 있는지 확인하고 사용 가능한 회원 권한만 부여한다. */
    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        // 1. 서명 검증된 토큰의 계정 ID로 현재 DB 정보를 조회한다.
        AuthDtos.Account account;
        try {
            account = profiles.findBySubject(jwt.getSubject()).orElseThrow(() ->
                    new OAuth2AuthenticationException(BearerTokenErrors.invalidToken("현재 계정을 확인할 수 없습니다.")));
        } catch (DataAccessException | TransactionException failure) {
            // DB 장애를 토큰 오류로 오해하지 않도록 구분하고 내부 접속 정보는 전달하지 않는다.
            throw new AuthenticationServiceException("현재 계정 상태를 확인할 수 없습니다.");
        }

        // 2. 미승인·반려·소속 불일치 병원은 로그인만 유지하고 병원 관리 권한은 주지 않는다.
        List<GrantedAuthority> authorities = account.role() != Role.HOSPITAL_ADMIN || account.canAccessHospital()
                ? List.of(new SimpleGrantedAuthority("ROLE_" + account.role().name())) : List.of();

        // 3. 같은 계정 정보로 이후 접근 검사와 내 정보 응답을 처리한다.
        return new AccountAuthenticationToken(jwt, authorities, account);
    }
}
