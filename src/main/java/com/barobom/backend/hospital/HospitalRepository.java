package com.barobom.backend.hospital;

import java.util.UUID;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

/** 승인된 병원의 기본 저장과 식별자 조회를 제공한다. */
public interface HospitalRepository extends JpaRepository<Hospital, UUID> {
    /** 같은 사업자등록번호로 이미 승인된 병원이 있는지 확인한다. */
    boolean existsByInformationBusinessRegistrationNumber(String businessRegistrationNumber);
    /** 병원명에 검색어가 포함된 실제 병원만 조회하며 검색 특수문자는 일반 글자로 취급한다. */
    Page<Hospital> findByInformationNameContaining(String keyword, Pageable pageable);

    /** 같은 병원의 정지·해제가 겹치면 순서대로 처리하도록 해당 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Hospital h where h.id = :id")
    Optional<Hospital> findForStatusChange(@Param("id") UUID id);

    /** 운영 일정·임시 휴무·예약처럼 병원 단위로 겹치면 안 되는 쓰기를 순서대로 처리하도록 병원 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Hospital h where h.id = :id")
    Optional<Hospital> findForUpdate(@Param("id") UUID id);
}
