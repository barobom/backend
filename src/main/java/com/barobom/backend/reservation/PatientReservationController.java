package com.barobom.backend.reservation;

import com.barobom.backend.common.ApiError;
import com.barobom.backend.security.AccountAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** 환자 본인의 예약 생성·목록·상세·일정 변경·취소 API다. 예약자는 인증된 계정이며 요청으로 받지 않는다. */
@RestController
@RequestMapping("/api/v1/patient/reservations")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED·ACCOUNT_SUSPENDED: ACTIVE 환자만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 현재 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class PatientReservationController {
    private final PatientReservationService reservations;

    /** 환자 예약 서비스를 연결한다. */
    public PatientReservationController(PatientReservationService reservations) { this.reservations = reservations; }

    /** 30분 칸 하나를 예약한다. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "예약 생성", description = "Idempotency-Key(영문·숫자·_·- 8~64자)가 필수입니다. 같은 키·같은 본문의 재요청은 기존 예약을 그대로 201로 반환하고, 같은 키·다른 본문은 409 IDEMPOTENCY_KEY_REUSED입니다. "
            + "병원 행을 잠근 뒤 칸을 다시 검사합니다. 휴무·점심·진료 시간 밖·지난 시각·14일 밖은 400 RESERVATION_SLOT_UNAVAILABLE, 이미 예약된 칸은 409 SLOT_NOT_AVAILABLE입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "확정된 예약"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST·RESERVATION_SLOT_UNAVAILABLE", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "HOSPITAL_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "SLOT_NOT_AVAILABLE·IDEMPOTENCY_KEY_REUSED", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ReservationDtos.Detail create(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Parameter(required = true, example = "7f8c2c1e-0b7a-4c55-9d1f-2b3a4c5d6e7f") @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ReservationDtos.Create input) {
        return reservations.create(authentication.getAccount(), idempotencyKey, input);
    }

    /** 다가오는 예약 또는 지난 예약을 조회한다. */
    @GetMapping
    @Operation(summary = "내 예약 목록", description = "period=UPCOMING(기본, 끝나지 않은 확정·내원 예약을 가까운 순)·PAST(끝났거나 취소·완료·미내원을 최근 순). page는 0부터, size는 기본 20·최대 50입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "예약 페이지"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: period·page·size 오류", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ReservationDtos.Page list(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Parameter(example = "UPCOMING") @RequestParam(defaultValue = "UPCOMING") String period,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return reservations.list(authentication.getAccount(), period, page, size);
    }

    /** 내 예약 상세를 조회한다. */
    @GetMapping("/{reservationId}")
    @Operation(summary = "내 예약 상세", description = "증상·직전 일정·취소 사유를 포함합니다. 다른 환자의 예약은 존재 여부를 알리지 않고 404입니다. 진료 메모는 포함하지 않습니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "예약 상세"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: ID 형식", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "RESERVATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ReservationDtos.Detail detail(@Parameter(hidden = true) AccountAuthenticationToken authentication, @PathVariable UUID reservationId) {
        return reservations.detail(authentication.getAccount(), reservationId);
    }

    /** 예약을 다른 칸으로 옮긴다. */
    @PatchMapping("/{reservationId}/schedule")
    @Operation(summary = "예약 일정 변경", description = "확정 상태이고 진료 시각 전인 예약만 변경합니다. expectedVersion이 현재와 다르면 409 CONCURRENT_MODIFICATION입니다. "
            + "새 칸은 생성과 같은 규칙으로 검사하며 자기 칸은 비어 있는 것으로 봅니다. 충돌하면 409이고 기존 예약은 그대로입니다. 직전 일정은 previousStartsAt으로 반환합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "변경된 예약"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST·RESERVATION_SLOT_UNAVAILABLE", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "RESERVATION_NOT_FOUND·HOSPITAL_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "SLOT_NOT_AVAILABLE·CONCURRENT_MODIFICATION·INVALID_STATUS_TRANSITION", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ReservationDtos.Detail reschedule(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID reservationId, @Valid @RequestBody ReservationDtos.Reschedule input) {
        return reservations.reschedule(authentication.getAccount(), reservationId, input);
    }

    /** 예약을 취소한다. */
    @PostMapping("/{reservationId}/cancel")
    @Operation(summary = "예약 취소", description = "확정 상태이고 진료 시각 전인 예약만 취소합니다. 이미 취소된 예약은 기존 기록 그대로 200입니다. 내원·완료·미내원 예약은 409 INVALID_STATUS_TRANSITION입니다. 취소된 예약은 삭제하지 않습니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "취소된 예약"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "RESERVATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION·INVALID_STATUS_TRANSITION", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ReservationDtos.Detail cancel(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID reservationId, @Valid @RequestBody ReservationDtos.Cancel input) {
        return reservations.cancel(authentication.getAccount(), reservationId, input);
    }
}
