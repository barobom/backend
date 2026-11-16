package com.barobom.backend.hospital;

import jakarta.persistence.*;
import java.util.UUID;

/** 승인된 병원이 실제 예약 운영에 사용할 요일별 일정이다. */
@Entity
@Table(name = "hospital_operating_hours", schema = "barobom")
public class HospitalOperatingHours {
    // 병원 ID와 요일을 묶어 같은 병원·요일의 중복 일정을 막는다.
    @EmbeddedId
    @AttributeOverride(name = "ownerId", column = @Column(name = "hospital_id", length = 36))
    private WeeklyHoursId id;
    @Embedded private OperatingHours hours;

    /** JPA가 저장된 병원 일정을 복원할 때 사용하는 기본 생성자다. */
    protected HospitalOperatingHours() { }
    /** 병원과 요일에 실제 운영 시간을 연결한다. */
    public static HospitalOperatingHours of(UUID hospitalId, int dayOfWeek, OperatingHours hours) {
        HospitalOperatingHours schedule = new HospitalOperatingHours();
        // 1. 병원 ID와 요일로 일정을 식별한다.
        schedule.id = new WeeklyHoursId(hospitalId, dayOfWeek);
        // 2. 해당 요일의 진료·점심시간 또는 휴무 정보를 연결한다.
        schedule.hours = hours;
        return schedule;
    }
    /** 병원 담당자가 변경한 요일 일정으로 교체한다. 이미 잡힌 예약 충돌 검사는 서비스가 먼저 수행한다. */
    public void change(OperatingHours next) { hours = java.util.Objects.requireNonNull(next).copy(); }
    /** 병원 ID와 요일로 구성된 식별자를 반환한다. */
    public WeeklyHoursId getId() { return id; }
    /** 실제 운영 시간 또는 휴무 정보를 반환한다. */
    public OperatingHours getHours() { return hours; }
}
