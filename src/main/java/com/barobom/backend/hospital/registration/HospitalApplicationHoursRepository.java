package com.barobom.backend.hospital.registration;

import com.barobom.backend.hospital.WeeklyHoursId;
import org.springframework.data.jpa.repository.JpaRepository;

/** 신청 ID와 요일로 신청 당시의 운영 일정을 저장하고 조회한다. */
public interface HospitalApplicationHoursRepository extends JpaRepository<HospitalApplicationHours, WeeklyHoursId> { }
