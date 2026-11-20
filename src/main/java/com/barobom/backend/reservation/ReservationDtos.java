package com.barobom.backend.reservation;

import com.barobom.backend.common.TimeConfig;
import com.barobom.backend.hospital.Hospital;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 환자 예약 입력·응답과 병원에서도 재사용하는 일정 변경·취소 입력이다. 환자 응답에는 진료 메모와 다른 환자 정보를 포함하지 않는다. */
public final class ReservationDtos {
    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private ReservationDtos() { }

    /** 병원 기준 날짜·시각을 +09:00 오프셋이 있는 ISO 8601 값으로 바꾼다. */
    static OffsetDateTime at(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(TimeConfig.SEOUL).toOffsetDateTime();
    }

    /** 30분 칸 하나다. 정원은 1명이라 remainingCapacity는 0 또는 1이다. */
    @Schema(name = "ReservationSlot")
    public record Slot(@Schema(example = "2026-11-18T10:00:00+09:00") OffsetDateTime startsAt,
            @Schema(example = "2026-11-18T10:30:00+09:00") OffsetDateTime endsAt,
            int remainingCapacity, boolean bookable, SlotCalculator.Reason reason) {
        /** 계산 결과를 응답 칸으로 바꾼다. */
        static Slot from(LocalDate date, SlotCalculator.Slot slot) {
            return new Slot(at(date, slot.start()), at(date, slot.end()), slot.bookable() ? 1 : 0, slot.bookable(), slot.reason());
        }
    }

    /** 한 날짜의 예약 가능 칸이다. 조회 결과가 예약 성공을 보장하지는 않으며 생성할 때 다시 검사한다. */
    @Schema(name = "ReservationAvailability")
    public record Availability(UUID hospitalId, @Schema(example = "2026-11-18") LocalDate date,
            @Schema(example = "Asia/Seoul") String timezone,
            @Schema(description = "정기 휴무 또는 임시 휴무면 true") boolean closed, List<Slot> slots) {
        /** 계산한 하루를 응답으로 바꾼다. */
        static Availability from(UUID hospitalId, SlotCalculator.Day day) {
            return new Availability(hospitalId, day.date(), "Asia/Seoul", day.closed(),
                    day.slots().stream().map(slot -> Slot.from(day.date(), slot)).toList());
        }
    }

    /** 예약 생성 요청이다. 예약자는 인증된 계정으로 정하므로 받지 않는다. */
    @Schema(name = "ReservationCreate")
    public record Create(@NotNull UUID hospitalId,
            @Schema(example = "2026-11-18T10:00:00+09:00", description = "칸 시작 시각. 다른 오프셋도 받으며 Asia/Seoul로 변환") @NotNull OffsetDateTime startsAt,
            @Schema(nullable = true, maxLength = 500, example = "기침과 미열") @Size(max = 500) String symptom) {
        /** 증상의 앞뒤 공백을 제거하고 빈 값은 null로 정규화한다. */
        public Create {
            symptom = symptom == null || symptom.isBlank() ? null : symptom.strip();
        }
    }

    /** 환자·병원의 공통 일정 변경 입력이다. expectedVersion이 현재 버전과 다르면 409다. */
    @Schema(name = "ReservationReschedule")
    public record Reschedule(@Schema(example = "2026-11-18T10:30:00+09:00") @NotNull OffsetDateTime startsAt,
            @Schema(example = "1") @NotNull @Min(1) Long expectedVersion) { }

    /** 환자·병원의 공통 예약 취소 입력이다. */
    @Schema(name = "ReservationCancel")
    public record Cancel(@Schema(example = "1") @NotNull @Min(1) Long expectedVersion,
            @Schema(nullable = true, maxLength = 200) @Size(max = 200) String reason) {
        /** 사유의 앞뒤 공백을 제거하고 빈 값은 null로 정규화한다. */
        public Cancel {
            reason = reason == null || reason.isBlank() ? null : reason.strip();
        }
    }

    /** 내 예약 목록의 한 항목이다. */
    @Schema(name = "PatientReservation")
    public record Item(UUID reservationId, ReservationStatus status, OffsetDateTime startsAt, OffsetDateTime endsAt,
            UUID hospitalId, String hospitalName, String departmentCode, String hospitalAddress,
            @JsonProperty("isToday") @Schema(description = "Asia/Seoul 기준 오늘 예약이면 true") boolean today,
            @Schema(example = "1") long version,
            @Schema(nullable = true, description = "취소 주체. 환자 본인이면 PATIENT, 병원이면 HOSPITAL(\"병원에서 취소한 예약\"). 취소되지 않았으면 null")
            ReservationActor cancelledBy,
            @Schema(nullable = true, description = "취소 사유. 생략했거나 취소되지 않았으면 null") String cancelReason) {
        /** 예약과 병원 정보에서 목록에 필요한 값만 꺼낸다. */
        static Item from(Reservation reservation, Hospital hospital, LocalDate today) {
            var info = hospital.getInformation();
            return new Item(reservation.getId(), reservation.getStatus(), at(reservation.getReservationDate(), reservation.getStartTime()),
                    at(reservation.getReservationDate(), reservation.getEndTime()), hospital.getId(), info.getName(),
                    info.getDepartmentCode(), address(hospital), reservation.getReservationDate().equals(today), reservation.apiVersion(),
                    reservation.getCancelledBy(), reservation.getCancelReason());
        }
    }

    /** 내 예약 상세다. 목록 항목에 증상·직전 일정·취소 주체·취소 사유를 더한다. 진료 메모는 포함하지 않는다. */
    @Schema(name = "PatientReservationDetail")
    public record Detail(UUID reservationId, ReservationStatus status, OffsetDateTime startsAt, OffsetDateTime endsAt,
            UUID hospitalId, String hospitalName, String departmentCode, String hospitalAddress,
            @JsonProperty("isToday") boolean today, @Schema(example = "1") long version,
            @Schema(nullable = true) String symptom,
            @Schema(nullable = true, description = "일정을 변경한 적이 있으면 직전 시작 시각") OffsetDateTime previousStartsAt,
            @Schema(nullable = true, description = "취소 주체. 환자 본인이면 PATIENT, 병원이면 HOSPITAL. 취소되지 않았으면 null")
            ReservationActor cancelledBy,
            @Schema(nullable = true) String cancelReason) {
        /** 예약과 병원 정보에서 상세에 필요한 값만 꺼낸다. */
        static Detail from(Reservation reservation, Hospital hospital, LocalDate today) {
            Item item = Item.from(reservation, hospital, today);
            OffsetDateTime previous = reservation.getPreviousDate() == null ? null
                    : at(reservation.getPreviousDate(), reservation.getPreviousStartTime());
            return new Detail(item.reservationId(), item.status(), item.startsAt(), item.endsAt(), item.hospitalId(),
                    item.hospitalName(), item.departmentCode(), item.hospitalAddress(), item.today(), item.version(),
                    reservation.getSymptom(), previous, item.cancelledBy(), item.cancelReason());
        }
    }

    /** 내 예약 목록 페이지다. */
    @Schema(name = "PatientReservationPage")
    public record Page(List<Item> items, int page, int size, long totalElements, int totalPages, boolean hasNext) { }

    /** 기본 주소와 상세 주소를 한 줄로 합친다. */
    private static String address(Hospital hospital) {
        var info = hospital.getInformation();
        return info.getAddressDetail() == null ? info.getAddress() : info.getAddress() + " " + info.getAddressDetail();
    }
}
