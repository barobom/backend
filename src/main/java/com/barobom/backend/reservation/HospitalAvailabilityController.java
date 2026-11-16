package com.barobom.backend.reservation;

import com.barobom.backend.common.ApiError;
import com.barobom.backend.security.AccountAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

/** 환자가 병원을 선택한 뒤 날짜별 예약 가능 칸을 조회하는 API다. /api/v1/hospitals/**는 환자만 사용한다. */
@RestController
@RequestMapping("/api/v1/hospitals")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED·ACCOUNT_SUSPENDED: ACTIVE 환자만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 현재 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class HospitalAvailabilityController {
    private final PatientReservationService reservations;

    /** 예약 가능 시간 계산 기능을 연결한다. */
    public HospitalAvailabilityController(PatientReservationService reservations) { this.reservations = reservations; }

    /** 날짜별 30분 칸과 예약 가능 여부를 반환한다. */
    @GetMapping("/{hospitalId}/availability")
    @Operation(summary = "날짜별 예약 가능 시간", description = "date(yyyy-MM-dd, Asia/Seoul)의 30분 칸을 진료 시작 시각부터 반환합니다. 정원은 칸당 1명입니다. "
            + "reason: OPEN(가능), LUNCH(점심), TEMPORARY_CLOSED(임시 휴무), FULL(예약됨), PAST(지난 시각), OUT_OF_RANGE(오늘부터 14일 밖), OUTSIDE_HOURS(진료 종료 초과). "
            + "정기 휴무일은 closed=true이고 slots가 비어 있습니다. 조회 결과가 예약 성공을 보장하지 않으며 생성할 때 다시 검사합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "그날의 칸 목록"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: date 누락·형식 오류, ID 형식", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "HOSPITAL_NOT_FOUND: 없거나 이용 정지된 병원", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ReservationDtos.Availability availability(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID hospitalId,
            @Parameter(example = "2026-11-18") @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return reservations.availability(authentication.getAccount(), hospitalId, date);
    }
}
