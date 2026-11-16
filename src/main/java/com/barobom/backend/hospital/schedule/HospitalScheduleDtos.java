package com.barobom.backend.hospital.schedule;

import com.barobom.backend.hospital.HospitalOperatingHours;
import com.barobom.backend.hospital.WeeklyHoursValidator;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/** 병원 담당자의 운영 일정·임시 휴무 화면에 필요한 입력과 응답만 정의한다. 엔티티는 노출하지 않는다. */
public final class HospitalScheduleDtos {
    private static final String TIME_PATTERN = "^(?:[01][0-9]|2[0-3]):[0-5][0-9]$";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    /** 예약 칸 길이는 병원별 설정 없이 30분으로 고정한다. */
    public static final int SLOT_MINUTES = 30;

    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private HospitalScheduleDtos() { }

    /** 월=1~일=7 한 요일의 진료 시간·점심시간 또는 정기 휴무다. */
    @Schema(name = "HospitalScheduleDay")
    public record Day(@NotNull @Min(1) @Max(7) Integer dayOfWeek, @NotNull Boolean closed,
            @Schema(nullable = true, example = "09:00", description = "HH:mm. 휴무일에는 null") @Pattern(regexp = TIME_PATTERN) String openTime,
            @Schema(nullable = true, example = "18:30", description = "HH:mm. 휴무일에는 null") @Pattern(regexp = TIME_PATTERN) String closeTime,
            @Schema(nullable = true, example = "13:00", description = "점심시간이 없으면 두 값 모두 null") @Pattern(regexp = TIME_PATTERN) String breakStart,
            @Schema(nullable = true, example = "14:00") @Pattern(regexp = TIME_PATTERN) String breakEnd) implements WeeklyHoursValidator.Day {
        /** 저장된 요일 일정을 HH:mm 형식으로 변환한다. */
        public static Day from(HospitalOperatingHours schedule) {
            var hours = schedule.getHours();
            return new Day(schedule.getId().getDayOfWeek(), hours.isClosed(), format(hours.getOpenTime()),
                    format(hours.getCloseTime()), format(hours.getBreakStart()), format(hours.getBreakEnd()));
        }
    }

    /** 7개 요일 전체를 한 번에 교체하는 요청이다. 일부 요일만 보내면 400이다. */
    @Schema(name = "HospitalScheduleUpdate")
    public record ScheduleUpdate(@NotNull @Size(min = 7, max = 7) List<@NotNull @Valid Day> weekly) { }

    /** 현재 요일별 일정과 고정된 예약 칸 길이다. */
    @Schema(name = "HospitalSchedule")
    public record Schedule(@Schema(example = "Asia/Seoul") String timezone,
            @Schema(example = "30", description = "예약 칸 길이(분). 현재 30분 고정") int slotMinutes,
            List<Day> weekly) {
        /** 월요일부터 정렬된 요일 일정으로 응답을 만든다. */
        public static Schedule from(List<HospitalOperatingHours> rows) {
            return new Schedule("Asia/Seoul", SLOT_MINUTES, rows.stream().map(Day::from).toList());
        }
    }

    /** 하루 단위 임시 휴무 추가 요청이다. 날짜는 Asia/Seoul 기준 오늘 이후여야 한다. */
    @Schema(name = "HospitalClosureInput")
    public record ClosureInput(@Schema(example = "2026-12-24", description = "yyyy-MM-dd (Asia/Seoul)") @NotNull LocalDate date,
            @Schema(nullable = true, maxLength = 100, example = "원장 학회 참석") @Size(max = 100) String reason) {
        /** 사유의 앞뒤 공백을 제거하고 빈 사유는 null로 정규화한다. */
        public ClosureInput {
            reason = reason == null || reason.isBlank() ? null : reason.strip();
        }
    }

    /** 저장된 임시 휴무 한 건이다. 작성자 계정 ID는 응답하지 않는다. */
    @Schema(name = "HospitalClosure")
    public record Closure(UUID id, @Schema(example = "2026-12-24") LocalDate date,
            @Schema(nullable = true) String reason, Instant createdAt) {
        /** 엔티티에서 화면에 필요한 값만 꺼낸다. */
        public static Closure from(HospitalClosure closure) {
            return new Closure(closure.getId(), closure.getClosureDate(), closure.getReason(), closure.getCreatedAt());
        }
    }

    /** 조회 기간의 임시 휴무 목록이다. */
    @Schema(name = "HospitalClosureList")
    public record ClosureList(List<Closure> items) { }

    /** null 시각은 그대로 두고 나머지는 HH:mm으로 바꾼다. */
    private static String format(LocalTime time) { return time == null ? null : time.format(TIME_FORMAT); }
}
