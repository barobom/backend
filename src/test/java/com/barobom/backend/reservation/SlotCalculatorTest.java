package com.barobom.backend.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.barobom.backend.hospital.OperatingHours;
import com.barobom.backend.reservation.SlotCalculator.Reason;
import java.time.*;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 30분 칸 생성과 점심·휴무·지난 시각·기간·예약됨 판정의 경계를 DB 없이 검증한다. */
class SlotCalculatorTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // 기준 시각: 2026-11-18(수) 10:15 Asia/Seoul
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 11, 18, 10, 15, 0, 0, SEOUL);
    private static final LocalDate TODAY = NOW.toLocalDate();
    private static final OperatingHours WEEKDAY = OperatingHours.openDay(LocalTime.of(9, 0), LocalTime.of(18, 30), LocalTime.of(13, 0), LocalTime.of(14, 0));

    /** 시각 문자열을 LocalTime으로 바꾼다. */
    private static LocalTime t(String value) { return LocalTime.parse(value); }

    /** 진료 시작부터 종료까지 30분 칸을 만들고 점심 두 칸은 LUNCH다. */
    @Test void buildsHalfHourSlotsAndMarksLunch() {
        var day = SlotCalculator.day(TODAY.plusDays(1), WEEKDAY, false, Set.of(), NOW);
        assertThat(day.closed()).isFalse();
        assertThat(day.slots()).hasSize(19);
        assertThat(day.slots().get(0).start()).isEqualTo(t("09:00"));
        assertThat(day.slots().get(18).end()).isEqualTo(t("18:30"));
        assertThat(day.slots()).filteredOn(slot -> slot.reason() == Reason.LUNCH).extracting(SlotCalculator.Slot::start)
                .containsExactly(t("13:00"), t("13:30"));
        assertThat(day.slots()).filteredOn(slot -> slot.reason() == Reason.OPEN).hasSize(17);
    }

    /** 오늘은 시작 시각이 지났거나 지금과 같은 칸이 PAST이고 다음 칸부터 가능하다. */
    @ParameterizedTest @CsvSource({"09:30,PAST", "10:00,PAST", "10:30,OPEN", "12:30,OPEN", "13:00,LUNCH", "14:00,OPEN", "18:00,OPEN"})
    void judgesTodayAroundNow(String start, Reason expected) {
        assertThat(SlotCalculator.check(TODAY, t(start), WEEKDAY, false, Set.of(), NOW)).isEqualTo(expected);
    }

    /** 시작 시각과 정확히 같은 현재 시각의 칸도 이미 시작한 것으로 본다. */
    @Test void slotStartingNowIsPast() {
        var exactly = NOW.withMinute(30);
        assertThat(SlotCalculator.check(TODAY, t("10:30"), WEEKDAY, false, Set.of(), exactly)).isEqualTo(Reason.PAST);
        assertThat(SlotCalculator.check(TODAY, t("11:00"), WEEKDAY, false, Set.of(), exactly)).isEqualTo(Reason.OPEN);
    }

    /** 오늘부터 14일째(오늘+13)까지만 예약할 수 있고 어제는 PAST다. */
    @ParameterizedTest @CsvSource({"-1,PAST", "0,OPEN", "13,OPEN", "14,OUT_OF_RANGE", "30,OUT_OF_RANGE"})
    void limitsBookingWindowToFourteenDays(int days, Reason expected) {
        assertThat(SlotCalculator.check(TODAY.plusDays(days), t("17:00"), WEEKDAY, false, Set.of(), NOW)).isEqualTo(expected);
    }

    /** 정기 휴무일은 칸이 없고 임시 휴무일은 모든 칸이 TEMPORARY_CLOSED다. */
    @Test void handlesWeeklyAndTemporaryClosures() {
        var weekly = SlotCalculator.day(TODAY.plusDays(1), OperatingHours.closedDay(), false, Set.of(), NOW);
        assertThat(weekly.closed()).isTrue();
        assertThat(weekly.slots()).isEmpty();
        assertThat(SlotCalculator.check(TODAY.plusDays(1), t("10:00"), OperatingHours.closedDay(), false, Set.of(), NOW)).isEqualTo(Reason.WEEKLY_CLOSED);
        assertThat(SlotCalculator.day(TODAY.plusDays(1), null, false, Set.of(), NOW).closed()).isTrue();
        var temporary = SlotCalculator.day(TODAY.plusDays(1), WEEKDAY, true, Set.of(), NOW);
        assertThat(temporary.closed()).isTrue();
        assertThat(temporary.slots()).allMatch(slot -> slot.reason() == Reason.TEMPORARY_CLOSED);
    }

    /** 예약된 칸은 FULL이고 나머지는 가능하다. 제외할 예약은 호출자가 taken에서 뺀다. */
    @Test void marksTakenSlotsFull() {
        var day = SlotCalculator.day(TODAY.plusDays(2), WEEKDAY, false, Set.of(t("09:00"), t("15:30")), NOW);
        assertThat(day.slots()).filteredOn(slot -> slot.reason() == Reason.FULL).extracting(SlotCalculator.Slot::start)
                .containsExactly(t("09:00"), t("15:30"));
    }

    /** 종료 시각이 칸 경계가 아니면 마지막 칸은 OUTSIDE_HOURS이고, 경계가 아닌 시작 시각도 OUTSIDE_HOURS다. */
    @Test void rejectsSlotsBeyondCloseOrOffGrid() {
        var hours = OperatingHours.openDay(t("09:00"), t("10:15"), null, null);
        var day = SlotCalculator.day(TODAY.plusDays(1), hours, false, Set.of(), NOW);
        assertThat(day.slots()).extracting(SlotCalculator.Slot::reason).containsExactly(Reason.OPEN, Reason.OPEN, Reason.OUTSIDE_HOURS);
        assertThat(SlotCalculator.check(TODAY.plusDays(1), t("09:15"), WEEKDAY, false, Set.of(), NOW)).isEqualTo(Reason.OUTSIDE_HOURS);
        assertThat(SlotCalculator.check(TODAY.plusDays(1), t("18:30"), WEEKDAY, false, Set.of(), NOW)).isEqualTo(Reason.OUTSIDE_HOURS);
        assertThat(SlotCalculator.check(TODAY.plusDays(1), t("08:30"), WEEKDAY, false, Set.of(), NOW)).isEqualTo(Reason.OUTSIDE_HOURS);
    }

    /** 진료 시작이 정각이 아니면 그 시각을 기준으로 칸을 만든다. 점심과 일부만 겹쳐도 LUNCH다. */
    @Test void anchorsSlotsAtOpeningTime() {
        var hours = OperatingHours.openDay(t("09:10"), t("12:00"), t("10:20"), t("10:50"));
        var day = SlotCalculator.day(TODAY.plusDays(1), hours, false, Set.of(), NOW);
        assertThat(day.slots()).extracting(SlotCalculator.Slot::start).startsWith(t("09:10"), t("09:40"), t("10:10"), t("10:40"));
        assertThat(day.slots()).extracting(SlotCalculator.Slot::reason).startsWith(Reason.OPEN, Reason.OPEN, Reason.LUNCH, Reason.LUNCH);
    }

    /** 자정 직전까지 진료하는 병원도 칸이 자정을 넘으면 멈춘다. */
    @Test void stopsAtMidnight() {
        var hours = OperatingHours.openDay(t("23:00"), t("23:59"), null, null);
        var day = SlotCalculator.day(TODAY.plusDays(1), hours, false, Set.of(), NOW);
        assertThat(day.slots()).extracting(SlotCalculator.Slot::reason).containsExactly(Reason.OPEN, Reason.OUTSIDE_HOURS);
    }

    /** 일정 변경 충돌 검사는 진료 시간·점심·칸 경계만 본다. */
    @ParameterizedTest @CsvSource({"09:00,true", "12:30,true", "13:00,false", "13:30,false", "18:00,true", "18:30,false", "08:30,false", "09:15,false"})
    void checksFitWithinHours(String start, boolean expected) {
        assertThat(SlotCalculator.fitsHours(WEEKDAY, t(start))).isEqualTo(expected);
        assertThat(SlotCalculator.fitsHours(OperatingHours.closedDay(), t(start))).isFalse();
    }
}
