package com.barobom.backend.hospital.registration;

import com.barobom.backend.hospital.OperatingHours;
import com.barobom.backend.hospital.WeeklyHoursId;
import jakarta.persistence.*;
import java.util.UUID;

/** 심사 중인 가입 신청의 요일별 일정을 보관하며 실제 운영 일정과 구분한다. */
@Entity
@Table(name = "hospital_application_hours", schema = "barobom")
public class HospitalApplicationHours {
    @EmbeddedId
    @AttributeOverride(name = "ownerId", column = @Column(name = "application_id", length = 36))
    private WeeklyHoursId id;
    @Embedded private OperatingHours hours;

    protected HospitalApplicationHours() { }
    public static HospitalApplicationHours of(UUID applicationId, int dayOfWeek, OperatingHours hours) {
        HospitalApplicationHours schedule = new HospitalApplicationHours();
        schedule.id = new WeeklyHoursId(applicationId, dayOfWeek);
        schedule.hours = hours;
        return schedule;
    }
    public WeeklyHoursId getId() { return id; }
    public OperatingHours getHours() { return hours; }
}
