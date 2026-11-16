package com.barobom.backend.hospital;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** 병원 ID와 요일로 실제 운영 일정을 저장하고 조회한다. */
public interface HospitalOperatingHoursRepository extends JpaRepository<HospitalOperatingHours, WeeklyHoursId> {
    /** 한 병원의 요일별 일정을 월요일부터 조회한다. */
    List<HospitalOperatingHours> findByIdOwnerIdOrderByIdDayOfWeekAsc(UUID hospitalId);
}
