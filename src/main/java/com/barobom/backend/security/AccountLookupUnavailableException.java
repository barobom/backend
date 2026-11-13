package com.barobom.backend.security;

import org.springframework.security.core.AuthenticationException;

/** 계정 DB 장애를 인증 실패 처리기까지 전달해 503으로 안내하는 내부 예외다. */
public class AccountLookupUnavailableException extends AuthenticationException {
    private static final long serialVersionUID = 1L;

    /** 접속 정보나 원래 DB 예외를 담지 않고 안전한 안내만 전달한다. */
    public AccountLookupUnavailableException() { super("현재 계정 상태를 확인할 수 없습니다."); }
}
