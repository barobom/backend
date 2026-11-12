package com.barobom.backend.hospital;

import org.springframework.data.jpa.repository.JpaRepository;

/** 병원 ID와 요일로 실제 운영 일정을 저장하고 조회한다. */
public interface HospitalOperatingHoursRepository extends JpaRepository<HospitalOperatingHours, WeeklyHoursId> { }
