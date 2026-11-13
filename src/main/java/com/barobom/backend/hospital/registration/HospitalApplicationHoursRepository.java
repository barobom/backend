package com.barobom.backend.hospital.registration;

import com.barobom.backend.hospital.WeeklyHoursId;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

/** 신청 ID와 요일로 신청 당시의 운영 일정을 저장하고 조회한다. */
public interface HospitalApplicationHoursRepository extends JpaRepository<HospitalApplicationHours, WeeklyHoursId> {
    /** 본인 신청의 운영 일정을 월요일부터 일요일 순서로 조회한다. */
    List<HospitalApplicationHours> findByIdOwnerIdOrderByIdDayOfWeekAsc(UUID applicationId);

    /** 승인 중 신청 일정이 바뀌지 않도록 월~일 일정을 잠그고 조회한다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select hours from HospitalApplicationHours hours where hours.id.ownerId = :applicationId order by hours.id.dayOfWeek")
    List<HospitalApplicationHours> findForReview(@Param("applicationId") UUID applicationId);
}
