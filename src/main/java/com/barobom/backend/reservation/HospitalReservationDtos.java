package com.barobom.backend.reservation;

import com.barobom.backend.auth.UserAccount;
import com.barobom.backend.common.ContactMasking;
import com.barobom.backend.common.TimeConfig;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/** 병원 담당자의 예약 목록·상세·일정 변경·취소·상태 변경·월간 달력 응답이다. 환자 연락처는 마스킹해서만 내보낸다. */
public final class HospitalReservationDtos {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private HospitalReservationDtos() { }

    /** 하루 목록의 한 예약이다. 진료 메모는 소속 병원 담당자에게만 보인다. */
    @Schema(name = "HospitalReservation")
    public record Item(UUID reservationId, @Schema(example = "2026-11-18") LocalDate date, @Schema(example = "10:00") String startTime, @Schema(example = "10:30") String endTime,
            @Schema(example = "30") int durationMinutes, UUID patientId, String patientName,
            @Schema(nullable = true, example = "010-****-0000") String maskedPhoneNumber,
            @JsonProperty("isFirstVisit") @Schema(description = "이 병원에서 이 예약 전에 진료 완료된 예약이 없으면 true") boolean firstVisit,
            ReservationStatus status,
            @Schema(nullable = true, description = "일정을 변경한 적이 있으면 직전 날짜") LocalDate previousDate,
            @Schema(nullable = true, example = "09:30", description = "일정을 변경한 적이 있으면 직전 시작 시각") String previousStartTime,
            @Schema(nullable = true) String symptom, @Schema(nullable = true) String memo,
            @Schema(nullable = true, example = "2026-11-18T10:40:00+09:00", description = "진료 메모 작성 시각(+09:00). 메모가 없으면 null") OffsetDateTime memoWrittenAt,
            @Schema(nullable = true, description = "취소 사유. 생략했거나 취소되지 않았으면 null") String cancelReason,
            @Schema(nullable = true, description = "취소 주체. 환자 취소면 PATIENT, 병원 취소면 HOSPITAL. 취소되지 않았으면 null") ReservationActor cancelledBy,
            @Schema(example = "1") long version) {
        /** 예약과 환자 계정에서 화면에 필요한 값만 꺼낸다. */
        static Item from(Reservation reservation, UserAccount patient, boolean firstVisit) {
            return new Item(reservation.getId(), reservation.getReservationDate(), reservation.getStartTime().format(TIME), reservation.getEndTime().format(TIME),
                    SlotCalculator.SLOT_MINUTES, reservation.getPatientAccountId(), patient.getName(), ContactMasking.phone(patient.getPhoneNumber()),
                    firstVisit, reservation.getStatus(), reservation.getPreviousDate(),
                    reservation.getPreviousStartTime() == null ? null : reservation.getPreviousStartTime().format(TIME),
                    reservation.getSymptom(), reservation.getMemo(),
                    reservation.getMemoWrittenAt() == null ? null : reservation.getMemoWrittenAt().atZone(TimeConfig.SEOUL).toOffsetDateTime(),
                    reservation.getCancelReason(), reservation.getCancelledBy(), reservation.apiVersion());
        }
    }

    /** Figma 상단 카드 세 개의 값이다. 상태 필터와 무관하게 그날 전체 기준이다. */
    @Schema(name = "HospitalReservationSummary")
    public record Summary(@Schema(description = "취소가 아닌 예약 수") long total,
            @Schema(description = "취소가 아니면서 일정을 변경한 적이 있는 예약 수") long rescheduled,
            @Schema(description = "그날 취소된 예약 수") long cancelled) { }

    /** 하루 예약 목록과 요약이다. 하루 칸 수가 정해져 있어 페이지로 나누지 않는다. */
    @Schema(name = "HospitalReservationDay")
    public record Day(@Schema(example = "2026-11-18") LocalDate date, @Schema(example = "Asia/Seoul") String timezone,
            Summary summary, List<Item> items) { }

    /** 내원·진료 완료·미내원 처리 요청이다. 진료 완료에는 메모가 필수다. */
    @Schema(name = "HospitalReservationStatusChange")
    public record StatusChange(@NotNull @Schema(description = "CHECKED_IN·COMPLETED·NO_SHOW만 요청할 수 있음. CONFIRMED·CANCELLED는 409") ReservationStatus status,
            @Schema(example = "1") @NotNull @Min(1) Long expectedVersion,
            @Schema(nullable = true, maxLength = 2000, description = "status=COMPLETED일 때 필수. 그 외에는 보내지 않음") @Size(max = 2000) String memo) {
        /** 메모의 앞뒤 공백을 제거하고 빈 값은 null로 정규화한다. */
        public StatusChange {
            memo = memo == null || memo.isBlank() ? null : memo.strip();
        }
    }

    /** 달력 한 칸이다. */
    @Schema(name = "HospitalCalendarDay")
    public record CalendarDay(@Schema(example = "2026-11-18") LocalDate date,
            @Schema(description = "취소를 제외한 예약 수") long reservationCount, long cancelledCount,
            @Schema(description = "정기 휴무 또는 임시 휴무") boolean closed) { }

    /** 한 달 전체 날짜의 예약 건수와 휴무 여부다. */
    @Schema(name = "HospitalCalendar")
    public record Calendar(@Schema(example = "2026-11") String month, @Schema(example = "Asia/Seoul") String timezone, List<CalendarDay> days) { }

    /** HH:mm 형식 시각이다. */
    static String time(LocalTime value) { return value == null ? null : value.format(TIME); }
}
