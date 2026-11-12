package com.barobom.backend.hospital.registration;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** 신청 식별자와 신청자 계정으로 병원 가입 신청을 조회한다. */
public interface HospitalSignupApplicationRepository extends JpaRepository<HospitalSignupApplication, UUID> {
    /** 해당 계정이 제출한 병원 가입 신청을 조회한다. */
    Optional<HospitalSignupApplication> findByApplicantAccountId(UUID applicantAccountId);
}
