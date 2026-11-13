package com.barobom.backend.auth;

import com.barobom.backend.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 가입에 동의한 안내 버전이 서버의 현재 버전과 일치하는지 확인한다. */
@Service
public class SignupPolicyService {
    // 개발용 최초 버전이다. 안내 본문을 변경할 때 프론트와 함께 버전을 갱신한다.
    private static final AuthDtos.SignupPolicy CURRENT = new AuthDtos.SignupPolicy("v1", "v1");

    /** 프론트가 동의 화면에서 사용할 현재 버전을 반환한다. */
    public AuthDtos.SignupPolicy current() { return CURRENT; }

    /** 오래됐거나 알 수 없는 버전으로 가입하는 것을 막는다. */
    public void validate(AuthDtos.Agreements agreements) {
        if (!CURRENT.termsVersion().equals(agreements.termsVersion())
                || !CURRENT.privacyVersion().equals(agreements.privacyVersion())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "AGREEMENT_VERSION_MISMATCH",
                    "동의 안내가 변경되었습니다. 현재 안내를 확인하고 다시 동의해 주세요.");
        }
    }
}
