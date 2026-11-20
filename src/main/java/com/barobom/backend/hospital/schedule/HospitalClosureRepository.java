package com.barobom.backend.hospital.schedule;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** 병원별 임시 휴무를 날짜 범위로 조회하고 소속 병원 조건으로만 단건을 찾는다. */
public interface HospitalClosureRepository extends JpaRepository<HospitalClosure, UUID> {
    /** 한 병원의 기간 안 임시 휴무를 날짜순으로 조회한다. 양 끝 날짜를 포함한다. */
    List<HospitalClosure> findByHospitalIdAndClosureDateBetweenOrderByClosureDateAsc(UUID hospitalId, LocalDate from, LocalDate to);

    /** 같은 병원에 같은 날짜의 휴무가 있는지 확인한다. */
    boolean existsByHospitalIdAndClosureDate(UUID hospitalId, LocalDate closureDate);

    /** 여러 병원의 기간 안 임시 휴무를 한 번에 조회한다. 양 끝 날짜를 포함한다. */
    List<HospitalClosure> findByHospitalIdInAndClosureDateBetween(Collection<UUID> hospitalIds, LocalDate from, LocalDate to);

    /** 다른 병원의 휴무는 존재 여부도 드러나지 않도록 소속 병원 조건을 함께 건다. */
    Optional<HospitalClosure> findByIdAndHospitalId(UUID id, UUID hospitalId);
}
