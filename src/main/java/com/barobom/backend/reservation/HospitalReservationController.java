package com.barobom.backend.reservation;

import com.barobom.backend.common.ApiError;
import com.barobom.backend.security.AccountAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

/** 승인된 병원 담당자가 소속 병원의 예약 조회·상세·예약 가능 시간·일정 변경·취소·진료 상태를 관리하는 API다. */
@RestController
@RequestMapping("/api/v1/hospital")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED·HOSPITAL_APPROVAL_REQUIRED·HOSPITAL_SUSPENDED: 승인·소속이 확인된 ACTIVE 병원 담당자만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 현재 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class HospitalReservationController {
    private final HospitalReservationService reservations;

    /** 병원 예약 관리 서비스를 연결한다. */
    public HospitalReservationController(HospitalReservationService reservations) { this.reservations = reservations; }

    /** 하루 예약 목록과 상단 요약을 반환한다. */
    @GetMapping("/reservations")
    @Operation(summary = "날짜별 예약 목록", description = "date(yyyy-MM-dd, Asia/Seoul)의 소속 병원 예약을 시간순으로 반환합니다. status로 거를 수 있으며 summary(total·rescheduled·cancelled)는 필터와 무관하게 그날 전체 기준입니다. "
            + "환자 연락처는 마스킹하고, isFirstVisit은 이 병원에서 이 예약 전에 진료 완료된 예약이 없으면 true입니다. 하루 칸 수가 정해져 있어 페이지로 나누지 않습니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "하루 예약과 요약"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: date 누락·형식, status 값 오류", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalReservationDtos.Day day(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Parameter(example = "2026-11-18") @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) ReservationStatus status) {
        return reservations.day(authentication, date, status);
    }

    /** 소속 병원 예약 하나를 조회한다. */
    @GetMapping("/reservations/{reservationId}")
    @Operation(summary = "병원 예약 상세", description = "로그인한 담당자의 소속 병원 예약 하나를 하루 목록·변경·취소 응답과 같은 HospitalReservation 형식으로 반환합니다. "
            + "증상·초진 여부(isFirstVisit)·마스킹 연락처·진료 메모와 작성 시각·직전 일정·취소 주체(cancelledBy)·취소 사유·version을 포함합니다. "
            + "없거나 다른 병원의 예약은 404입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "병원 예약"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: UUID 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "RESERVATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalReservationDtos.Item detail(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID reservationId) {
        return reservations.detail(authentication, reservationId);
    }

    /** 일정 변경 화면에서 고를 수 있는 소속 병원의 날짜별 칸을 반환한다. */
    @GetMapping("/availability")
    @Operation(summary = "병원 예약 가능 시간", description = "소속 병원의 date(yyyy-MM-dd, Asia/Seoul) 30분 칸을 환자용 예약 가능 시간과 같은 계산·응답 형식으로 반환합니다. "
            + "excludeReservationId를 보내면 그 예약의 현재 칸을 빈 칸으로 계산하므로 일정 변경 화면에서 사용합니다. 다른 병원의 예약 ID면 404입니다. "
            + "조회 결과가 변경 성공을 보장하지 않으며 일정 변경 때 다시 검사합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "그날의 칸 목록"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: date 누락·형식 오류, UUID 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "RESERVATION_NOT_FOUND: excludeReservationId가 없거나 다른 병원 예약", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ReservationDtos.Availability availability(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Parameter(example = "2026-11-18") @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Parameter(description = "일정을 변경할 예약 ID. 그 예약의 현재 칸을 빈 칸으로 계산") @RequestParam(required = false) UUID excludeReservationId) {
        return reservations.availability(authentication, date, excludeReservationId);
    }

    /** 내원·진료 완료·미내원으로 바꾼다. */
    @PatchMapping("/reservations/{reservationId}/status")
    @Operation(summary = "내원·진료 완료·미내원 처리", description = "CONFIRMED→CHECKED_IN, CHECKED_IN→COMPLETED(memo 필수), 진료 시각이 지난 CONFIRMED→NO_SHOW만 허용합니다. "
            + "같은 상태로 다시 요청하면 기존 기록 그대로 200입니다. 그 외 전이는 409 INVALID_STATUS_TRANSITION, expectedVersion 불일치는 409 CONCURRENT_MODIFICATION입니다. 다른 병원의 예약은 404입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "변경된 예약"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 진료 완료 메모 누락, 완료 외 메모 전송, 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "RESERVATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "INVALID_STATUS_TRANSITION·CONCURRENT_MODIFICATION", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalReservationDtos.Item changeStatus(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID reservationId, @Valid @RequestBody HospitalReservationDtos.StatusChange input) {
        return reservations.changeStatus(authentication, reservationId, input);
    }

    /** 자기 병원의 진료 전 확정 예약을 새 날짜·시각으로 옮긴다. */
    @PatchMapping("/reservations/{reservationId}/schedule")
    @Operation(summary = "병원 예약 일정 변경", description = "로그인한 담당자의 소속 병원 예약만 변경합니다. 진료 시작 전 CONFIRMED만 가능하며 startsAt·expectedVersion을 보냅니다. "
            + "시각은 오프셋이 있는 ISO 8601이며 Asia/Seoul로 변환합니다. 오늘부터 14일 이내의 진료 시작 기준 30분 칸만 가능하고 점심·정기/임시 휴무·중복 예약은 거절합니다. "
            + "예약 ID·병원·환자는 유지하고 직전 일정과 실제 담당자를 기록합니다. 다른 병원 예약은 404이며 성공 후 하루 목록·달력과 환자 조회에 반영됩니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "변경된 병원 예약과 최신 version"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST / RESERVATION_SLOT_UNAVAILABLE: 입력·같은 시간·칸 경계·점심·휴무·기간 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "RESERVATION_NOT_FOUND / HOSPITAL_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION / INVALID_STATUS_TRANSITION / SLOT_NOT_AVAILABLE: 버전·예약 상태·칸 중복 충돌", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalReservationDtos.Item reschedule(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID reservationId, @Valid @RequestBody ReservationDtos.Reschedule input) {
        return reservations.reschedule(authentication, reservationId, input);
    }

    /** 자기 병원의 진료 전 확정 예약을 취소하고 기존 취소의 재요청은 유지한다. */
    @PostMapping("/reservations/{reservationId}/cancel")
    @Operation(summary = "병원 예약 취소", description = "로그인한 담당자의 소속 병원 예약만 취소합니다. 진료 시작 전 CONFIRMED만 가능하며 expectedVersion과 선택 사유 reason(최대 200자)을 보냅니다. "
            + "사유의 앞뒤 공백을 제거하고 빈 값은 null로 저장합니다. 예약 행은 남기고 담당자·시각·사유를 서버에서 기록합니다. "
            + "이미 취소된 예약은 유효한 형식의 재요청이면 버전·사유와 관계없이 최초 기록 그대로 200을 반환합니다. 다른 병원 예약은 404입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "취소된 병원 예약과 cancelReason·최신 version"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: UUID·버전·취소 사유 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "RESERVATION_NOT_FOUND / HOSPITAL_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION / INVALID_STATUS_TRANSITION: 버전·예약 상태 충돌", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalReservationDtos.Item cancel(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID reservationId, @Valid @RequestBody ReservationDtos.Cancel input) {
        return reservations.cancel(authentication, reservationId, input);
    }

    /** 월간 날짜별 예약 건수를 반환한다. */
    @GetMapping("/calendar")
    @Operation(summary = "월간 예약 건수", description = "month(YYYY-MM, Asia/Seoul)의 모든 날짜에 대해 취소를 제외한 reservationCount, 별도 cancelledCount, 정기·임시 휴무 closed를 반환합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "월의 모든 날짜"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: month 누락·형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalReservationDtos.Calendar calendar(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Parameter(example = "2026-11") @RequestParam String month) {
        return reservations.calendar(authentication, month);
    }
}
