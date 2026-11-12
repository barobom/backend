package com.barobom.backend.hospital.registration;

import com.barobom.backend.hospital.OperatingHours;
import com.barobom.backend.hospital.WeeklyHoursId;
import jakarta.persistence.*;
import java.util.UUID;

/** 심사 중인 가입 신청의 요일별 일정을 보관하며 실제 운영 일정과 구분한다. */
@Entity
@Table(name = "hospital_application_hours", schema = "barobom")
public class HospitalApplicationHours {
    // 신청 ID와 요일을 묶어 신청 당시의 일정을 구분한다.
    @EmbeddedId
    @AttributeOverride(name = "ownerId", column = @Column(name = "application_id", length = 36))
    private WeeklyHoursId id;
    @Embedded private OperatingHours hours;

    /** JPA가 저장된 신청 일정을 복원할 때 사용하는 기본 생성자다. */
    protected HospitalApplicationHours() { }
    /** 가입 신청과 요일에 신청 당시 운영 시간을 연결한다. */
    public static HospitalApplicationHours of(UUID applicationId, int dayOfWeek, OperatingHours hours) {
        HospitalApplicationHours schedule = new HospitalApplicationHours();
        // 1. 신청 ID와 요일로 일정을 식별한다.
        schedule.id = new WeeklyHoursId(applicationId, dayOfWeek);
        // 2. 신청 당시의 진료·점심시간 또는 휴무 정보를 연결한다.
        schedule.hours = hours;
        return schedule;
    }
    /** 신청 ID와 요일로 구성된 식별자를 반환한다. */
    public WeeklyHoursId getId() { return id; }
    /** 신청 당시 운영 시간 또는 휴무 정보를 반환한다. */
    public OperatingHours getHours() { return hours; }
}
