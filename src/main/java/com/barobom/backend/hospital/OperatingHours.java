package com.barobom.backend.hospital;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.LocalTime;

/** 한 요일의 진료·점심시간 또는 정기 휴무를 나타내며 신청/실제 일정에서 함께 사용한다. */
@Embeddable
public class OperatingHours {
    @Column(nullable = false, columnDefinition = "boolean") private boolean closed;
    @Column(name = "open_time") private LocalTime openTime;
    @Column(name = "close_time") private LocalTime closeTime;
    @Column(name = "break_start") private LocalTime breakStart;
    @Column(name = "break_end") private LocalTime breakEnd;

    protected OperatingHours() { }
    public static OperatingHours closedDay() {
        OperatingHours hours = new OperatingHours();
        hours.closed = true;
        return hours;
    }
    public static OperatingHours openDay(LocalTime openTime, LocalTime closeTime,
            LocalTime breakStart, LocalTime breakEnd) {
        OperatingHours hours = new OperatingHours();
        hours.openTime = openTime;
        hours.closeTime = closeTime;
        hours.breakStart = breakStart;
        hours.breakEnd = breakEnd;
        return hours;
    }
    public boolean isClosed() { return closed; }
    public LocalTime getOpenTime() { return openTime; }
    public LocalTime getCloseTime() { return closeTime; }
    public LocalTime getBreakStart() { return breakStart; }
    public LocalTime getBreakEnd() { return breakEnd; }
}
