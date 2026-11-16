package com.barobom.backend.reservation;

import com.barobom.backend.hospital.OperatingHours;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 하루의 30분 예약 칸과 예약 가능 여부를 계산하는 순수 클래스다. DB·시계에 의존하지 않으며 모든 입력을 인자로 받는다.
 * 칸은 진료 시작 시각부터 30분 간격으로 만들고 한 칸 정원은 1명이다.
 */
public final class SlotCalculator {
    /** 예약 칸 길이(분)다. */
    public static final int SLOT_MINUTES = 30;
    /** 오늘을 포함해 예약할 수 있는 날짜 수다. */
    public static final int BOOKING_DAYS = 14;

    /** 계산 규칙만 제공하므로 직접 생성하지 않는다. */
    private SlotCalculator() { }

    /** 칸을 예약할 수 없는 이유다. OPEN만 예약할 수 있다. */
    public enum Reason {
        /** 예약 가능. */ OPEN,
        /** 점심시간과 겹침. */ LUNCH,
        /** 정기 휴무 요일. */ WEEKLY_CLOSED,
        /** 임시 휴무 날짜. */ TEMPORARY_CLOSED,
        /** 이미 예약된 칸. */ FULL,
        /** 이미 시작했거나 지난 칸. */ PAST,
        /** 예약 가능 기간(오늘부터 14일) 밖. */ OUT_OF_RANGE,
        /** 진료 종료 시각을 넘는 칸이거나 칸 경계가 아님. */ OUTSIDE_HOURS
    }

    /** 한 칸의 시작·종료와 판정 결과다. */
    public record Slot(LocalTime start, LocalTime end, Reason reason) {
        /** 예약할 수 있는 칸인지 반환한다. */
        public boolean bookable() { return reason == Reason.OPEN; }
    }

    /** 하루의 휴무 여부와 칸 목록이다. 정기 휴무일은 칸이 없다. */
    public record Day(LocalDate date, boolean closed, List<Slot> slots) { }

    /**
     * 대상 날짜의 칸을 계산한다.
     * @param hours 그 요일의 운영 시간. 일정이 없으면 null이며 정기 휴무로 취급한다.
     * @param temporaryClosed 그날 임시 휴무 여부
     * @param taken 그날 취소되지 않은 예약의 시작 시각
     * @param now Asia/Seoul 기준 현재 시각
     */
    public static Day day(LocalDate date, OperatingHours hours, boolean temporaryClosed, Set<LocalTime> taken, ZonedDateTime now) {
        // 1. 정기 휴무 요일에는 칸이 없다.
        if (hours == null || hours.isClosed()) return new Day(date, true, List.of());
        LocalDate today = now.toLocalDate();
        LocalTime nowTime = now.toLocalTime();
        List<Slot> slots = new ArrayList<>();
        // 2. 진료 시작부터 30분 간격으로 칸을 만든다. 자정을 넘기면 멈춘다.
        for (LocalTime start = hours.getOpenTime(); start.isBefore(hours.getCloseTime()); ) {
            LocalTime end = start.plusMinutes(SLOT_MINUTES);
            boolean wraps = !end.isAfter(start);
            slots.add(new Slot(start, end, reason(date, start, end, wraps, hours, temporaryClosed, taken, today, nowTime)));
            if (wraps) break;
            start = end;
        }
        return new Day(date, temporaryClosed, List.copyOf(slots));
    }

    /** 한 칸의 판정 결과를 반환한다. 칸 경계가 아니거나 진료 시간 밖이면 OUTSIDE_HOURS다. */
    public static Reason check(LocalDate date, LocalTime start, OperatingHours hours, boolean temporaryClosed,
            Set<LocalTime> taken, ZonedDateTime now) {
        Day day = day(date, hours, temporaryClosed, taken, now);
        if (day.slots().isEmpty()) return Reason.WEEKLY_CLOSED;
        return day.slots().stream().filter(slot -> slot.start().equals(start)).findFirst()
                .map(Slot::reason).orElse(Reason.OUTSIDE_HOURS);
    }

    /** 운영 일정만 기준으로 칸이 진료 시간 안에 있고 점심과 겹치지 않는지 확인한다. 일정 변경 충돌 검사에 사용한다. */
    public static boolean fitsHours(OperatingHours hours, LocalTime start) {
        if (hours == null || hours.isClosed()) return false;
        LocalTime open = hours.getOpenTime();
        LocalTime end = start.plusMinutes(SLOT_MINUTES);
        if (start.isBefore(open) || !end.isAfter(start) || end.isAfter(hours.getCloseTime())) return false;
        if (ChronoUnit.MINUTES.between(open, start) % SLOT_MINUTES != 0) return false;
        return !overlapsLunch(hours, start, end);
    }

    /** 우선순위: 기간 밖·지난 날짜 → 임시 휴무 → 점심 → 종료 초과 → 지난 칸 → 예약됨 → 가능. */
    private static Reason reason(LocalDate date, LocalTime start, LocalTime end, boolean wraps, OperatingHours hours,
            boolean temporaryClosed, Set<LocalTime> taken, LocalDate today, LocalTime nowTime) {
        if (date.isBefore(today)) return Reason.PAST;
        if (date.isAfter(today.plusDays(BOOKING_DAYS - 1))) return Reason.OUT_OF_RANGE;
        if (temporaryClosed) return Reason.TEMPORARY_CLOSED;
        if (!wraps && overlapsLunch(hours, start, end)) return Reason.LUNCH;
        if (wraps || end.isAfter(hours.getCloseTime())) return Reason.OUTSIDE_HOURS;
        if (date.equals(today) && !start.isAfter(nowTime)) return Reason.PAST;
        if (taken.contains(start)) return Reason.FULL;
        return Reason.OPEN;
    }

    /** 점심시간이 있고 칸과 한 순간이라도 겹치는지 확인한다. */
    private static boolean overlapsLunch(OperatingHours hours, LocalTime start, LocalTime end) {
        return hours.getBreakStart() != null && start.isBefore(hours.getBreakEnd()) && end.isAfter(hours.getBreakStart());
    }
}
