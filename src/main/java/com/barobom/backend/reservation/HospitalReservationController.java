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

/** 승인된 병원 담당자가 소속 병원의 예약을 날짜·월 단위로 보고 내원·진료 완료·미내원을 처리하는 API다. 병원 쪽 취소는 제공하지 않는다. */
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
