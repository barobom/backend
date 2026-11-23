package com.barobom.backend.hospital.registration;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;

/** 신청 식별자와 신청자 계정으로 병원 가입 신청을 조회한다. */
public interface HospitalSignupApplicationRepository extends JpaRepository<HospitalSignupApplication, UUID> {
    /** 해당 계정이 제출한 병원 가입 신청을 조회한다. */
    Optional<HospitalSignupApplication> findByApplicantAccountId(UUID applicantAccountId);

    /** 승인된 병원 ID로 연결된 가입 신청을 조회한다. 기존 병원은 신청이 없을 수 있다. */
    Optional<HospitalSignupApplication> findByApprovedHospitalId(UUID hospitalId);

    /** 선택한 심사 상태의 신청 목록을 페이지로 조회한다. */
    Page<HospitalSignupApplication> findByStatus(HospitalApplicationStatus status, Pageable pageable);

    /** 페이지 크기와 관계없는 상태별 전체 신청 건수를 센다. */
    long countByStatus(HospitalApplicationStatus status);

    /** 같은 신청의 승인·반려·반려 취소가 동시에 처리되지 않도록 신청 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select application from HospitalSignupApplication application where application.id = :id")
    Optional<HospitalSignupApplication> findForReview(@Param("id") UUID id);
}
