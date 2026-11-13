package com.barobom.backend.auth;

import com.barobom.backend.hospital.registration.*;
import com.barobom.backend.hospital.HospitalRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** DB의 현재 계정·신청 상태를 읽어 로그인 응답과 접근 판단에 같은 정보를 제공한다. */
@Service
@Transactional(readOnly = true)
public class AccountProfileService {
    private final UserAccountRepository accounts;
    private final HospitalSignupApplicationRepository applications;
    private final HospitalRepository hospitals;

    /** 계정·병원 신청·현재 병원 이용 상태 조회 기능을 연결한다. */
    public AccountProfileService(UserAccountRepository accounts, HospitalSignupApplicationRepository applications, HospitalRepository hospitals) {
        this.accounts = accounts;
        this.applications = applications;
        this.hospitals = hospitals;
    }

    /** 토큰의 계정 ID로 현재 프로필을 조회하며 없는 계정은 빈 결과로 반환한다. */
    public Optional<AuthDtos.Account> findBySubject(String subject) {
        // 1. 토큰의 계정 ID를 DB에서 사용할 UUID로 변환한다.
        UUID accountId;
        try { accountId = UUID.fromString(subject); }
        catch (IllegalArgumentException e) { return Optional.empty(); }
        // 2. 실제 계정이 있을 때만 현재 프로필을 만든다.
        return accounts.findById(accountId).map(this::profile);
    }

    /** 계정과 신청 정보를 합치고 승인된 소속 병원만 응답에 포함한다. */
    public AuthDtos.Account profile(UserAccount account) {
        // 1. 환자·플랫폼 관리자는 병원 신청 상태와 소속을 갖지 않는다.
        if (account.getRole() != Role.HOSPITAL_ADMIN) return AuthDtos.Account.from(account, null, null, null);

        // 2. 병원 계정은 현재 DB의 신청 상태를 확인한다.
        HospitalSignupApplication application = applications.findByApplicantAccountId(account.getId()).orElse(null);
        HospitalApplicationStatus status = application == null ? null : application.getStatus();

        // 3. 승인된 병원과 계정 소속이 같을 때만 접근할 병원 ID를 제공한다.
        UUID hospitalId = status == HospitalApplicationStatus.APPROVED
                && Objects.equals(account.getHospitalId(), application.getApprovedHospitalId())
                ? account.getHospitalId() : null;
        // 4. 실제 병원의 현재 이용 상태를 확인한다. 정지돼도 소속 ID는 안내용으로 유지한다.
        var hospital = hospitalId == null ? null : hospitals.findById(hospitalId).orElse(null);
        return AuthDtos.Account.from(account, status, hospital == null ? null : hospitalId,
                hospital == null ? null : hospital.getStatus());
    }
}
