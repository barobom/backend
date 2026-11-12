package com.barobom.backend.security;

import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** 병원별 데이터에 접근하기 전에 승인 여부와 현재 소속 병원을 검사한다. */
@Component
public class HospitalAccess {
    /** 승인된 병원 운영자가 자신의 병원에 접근하는 경우만 허용한다. */
    public void requireOwnHospital(AccountAuthenticationToken authentication, UUID requestedHospital) {
        // 1. 요청 인증 과정에서 DB로 확인한 승인·소속 정보를 사용한다.
        var account = authentication.getAccount();
        // 2. 토큰의 과거 hospital_id 대신 현재 접근 가능한 병원 ID와 비교한다.
        if (!account.canAccessHospital() || !account.hospitalId().equals(requestedHospital)) {
            throw new AccessDeniedException("접근할 수 있는 소속 병원이 아닙니다.");
        }
    }
}
