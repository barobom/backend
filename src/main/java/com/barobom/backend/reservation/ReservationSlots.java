package com.barobom.backend.reservation;

import com.barobom.backend.common.TimeConfig;
import com.barobom.backend.hospital.HospitalOperatingHours;
import com.barobom.backend.hospital.HospitalOperatingHoursRepository;
import com.barobom.backend.hospital.WeeklyHoursId;
import com.barobom.backend.hospital.schedule.HospitalClosureRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 병원의 운영 일정·임시 휴무·활성 예약을 읽어 SlotCalculator에 넘긴다. 호출한 트랜잭션 안에서 읽는다. */
@Component
public class ReservationSlots {
    private final HospitalOperatingHoursRepository operatingHours;
    private final HospitalClosureRepository closures;
    private final ReservationRepository reservations;
    private final Clock clock;

    /** 일정·휴무·예약 저장소와 기준 시계를 연결한다. */
    public ReservationSlots(HospitalOperatingHoursRepository operatingHours, HospitalClosureRepository closures,
            ReservationRepository reservations, Clock clock) {
        this.operatingHours = operatingHours; this.closures = closures; this.reservations = reservations; this.clock = clock;
    }

    /** Asia/Seoul 기준 현재 시각이다. */
    public ZonedDateTime now() { return ZonedDateTime.now(clock.withZone(TimeConfig.SEOUL)); }

    /** 대상 날짜의 칸을 계산한다. excludeReservationId의 칸은 비어 있는 것으로 본다. */
    public SlotCalculator.Day day(UUID hospitalId, LocalDate date, UUID excludeReservationId) {
        var hours = operatingHours.findById(new WeeklyHoursId(hospitalId, date.getDayOfWeek().getValue()))
                .map(HospitalOperatingHours::getHours).orElse(null);
        boolean closed = closures.existsByHospitalIdAndClosureDate(hospitalId, date);
        var taken = new HashSet<>(reservations.findTakenStartTimes(hospitalId, date, excludeReservationId));
        return SlotCalculator.day(date, hours, closed, taken, now());
    }

    /** 한 칸을 다시 판정한다. 예약 생성·변경 트랜잭션 안에서 병원 행을 잠근 뒤 호출한다. */
    public SlotCalculator.Reason check(UUID hospitalId, LocalDate date, LocalTime start, UUID excludeReservationId) {
        var day = day(hospitalId, date, excludeReservationId);
        if (day.slots().isEmpty()) return SlotCalculator.Reason.WEEKLY_CLOSED;
        return day.slots().stream().filter(slot -> slot.start().equals(start)).findFirst()
                .map(SlotCalculator.Slot::reason).orElse(SlotCalculator.Reason.OUTSIDE_HOURS);
    }
}
