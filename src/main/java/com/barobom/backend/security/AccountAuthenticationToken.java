package com.barobom.backend.security;

import com.barobom.backend.auth.AuthDtos;
import java.util.Collection;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** 한 요청에서 확인한 현재 계정 정보를 보관해 권한 검사와 내 정보 응답에 함께 사용한다. */
public class AccountAuthenticationToken extends JwtAuthenticationToken {
    private static final long serialVersionUID = 1L;
    private final AuthDtos.Account account;

    /** 검증된 JWT와 DB에서 결정한 권한·계정 정보를 연결한다. */
    public AccountAuthenticationToken(Jwt jwt, Collection<? extends GrantedAuthority> authorities, AuthDtos.Account account) {
        super(jwt, authorities, account.id().toString());
        this.account = account;
    }

    /** 이번 요청에서 DB로 확인한 계정 정보를 반환한다. */
    public AuthDtos.Account getAccount() { return account; }
}
