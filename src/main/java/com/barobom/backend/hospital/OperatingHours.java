package com.barobom.backend.hospital;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.LocalTime;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 한 요일의 진료·점심시간 또는 정기 휴무를 나타내며 신청/실제 일정에서 함께 사용한다. */
@Embeddable
public class OperatingHours {
    @Column(nullable = false, columnDefinition = "boolean") private boolean closed;
    // 진료 시각은 시간대 없는 값이다. JVM 기본 시간대로 변환하지 않고 JDBC 4.2로 직접 저장한다.
    @JdbcTypeCode(SqlTypes.LOCAL_TIME) @Column(name = "open_time") private LocalTime openTime;
    @JdbcTypeCode(SqlTypes.LOCAL_TIME) @Column(name = "close_time") private LocalTime closeTime;
    @JdbcTypeCode(SqlTypes.LOCAL_TIME) @Column(name = "break_start") private LocalTime breakStart;
    @JdbcTypeCode(SqlTypes.LOCAL_TIME) @Column(name = "break_end") private LocalTime breakEnd;

    /** JPA가 운영 시간 값을 복원할 때 사용하는 기본 생성자다. */
    protected OperatingHours() { }
    /** 진료·점심시간 없이 정기 휴무일을 생성한다. */
    public static OperatingHours closedDay() {
        OperatingHours hours = new OperatingHours();
        // 휴무일의 시간 값은 모두 NULL로 유지한다.
        hours.closed = true;
        return hours;
    }
    /** 진료 시간과 선택한 점심시간으로 진료일을 생성한다. */
    public static OperatingHours openDay(LocalTime openTime, LocalTime closeTime,
            LocalTime breakStart, LocalTime breakEnd) {
        // 1. 기본값 closed=false인 진료일에 시작·종료 시간을 설정한다.
        OperatingHours hours = new OperatingHours();
        hours.openTime = openTime;
        hours.closeTime = closeTime;
        // 2. 점심시간을 설정한다. 점심시간이 없으면 두 값 모두 NULL이다.
        hours.breakStart = breakStart;
        hours.breakEnd = breakEnd;
        return hours;
    }
    /** 신청 일정과 실제 운영 일정이 같은 객체를 공유하지 않도록 값을 복사한다. */
    public OperatingHours copy() {
        return closed ? closedDay() : openDay(openTime, closeTime, breakStart, breakEnd);
    }
    /** 정기 휴무 여부를 반환한다. */
    public boolean isClosed() { return closed; }
    /** 진료 시작 시각을 반환한다. */
    public LocalTime getOpenTime() { return openTime; }
    /** 진료 종료 시각을 반환한다. */
    public LocalTime getCloseTime() { return closeTime; }
    /** 점심시간 시작 시각을 반환한다. */
    public LocalTime getBreakStart() { return breakStart; }
    /** 점심시간 종료 시각을 반환한다. */
    public LocalTime getBreakEnd() { return breakEnd; }
}
