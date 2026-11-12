package com.barobom.backend.hospital;

import jakarta.persistence.*;
import java.util.UUID;

/** 승인된 병원이 실제 예약 운영에 사용할 요일별 일정이다. */
@Entity
@Table(name = "hospital_operating_hours", schema = "barobom")
public class HospitalOperatingHours {
    @EmbeddedId
    @AttributeOverride(name = "ownerId", column = @Column(name = "hospital_id", length = 36))
    private WeeklyHoursId id;
    @Embedded private OperatingHours hours;

    protected HospitalOperatingHours() { }
    public static HospitalOperatingHours of(UUID hospitalId, int dayOfWeek, OperatingHours hours) {
        HospitalOperatingHours schedule = new HospitalOperatingHours();
        schedule.id = new WeeklyHoursId(hospitalId, dayOfWeek);
        schedule.hours = hours;
        return schedule;
    }
    public WeeklyHoursId getId() { return id; }
    public OperatingHours getHours() { return hours; }
}
