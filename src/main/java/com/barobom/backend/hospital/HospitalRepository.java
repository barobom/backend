package com.barobom.backend.hospital;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** 승인된 병원의 기본 저장과 식별자 조회를 제공한다. */
public interface HospitalRepository extends JpaRepository<Hospital, UUID> {
    /** 같은 사업자등록번호로 이미 승인된 병원이 있는지 확인한다. */
    boolean existsByInformationBusinessRegistrationNumber(String businessRegistrationNumber);
}
