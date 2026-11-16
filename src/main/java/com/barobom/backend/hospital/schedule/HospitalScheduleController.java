package com.barobom.backend.hospital.schedule;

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
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** 승인된 병원 담당자가 소속 병원의 요일별 운영 일정과 임시 휴무를 관리하는 API다. 병원 ID는 경로로 받지 않는다. */
@RestController
@RequestMapping("/api/v1/hospital")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED·HOSPITAL_APPROVAL_REQUIRED·HOSPITAL_SUSPENDED: 승인·소속이 확인된 ACTIVE 병원 담당자만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 현재 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class HospitalScheduleController {
    private final HospitalScheduleService schedules;

    /** 운영 일정·임시 휴무 서비스를 연결한다. */
    public HospitalScheduleController(HospitalScheduleService schedules) { this.schedules = schedules; }

    /** 소속 병원의 월~일 운영 일정을 조회한다. */
    @GetMapping("/schedule")
    @Operation(summary = "병원 운영 일정 조회", description = "소속 병원의 월(1)~일(7) 진료·점심시간과 정기 휴무를 월요일부터 반환합니다. 시각은 HH:mm(Asia/Seoul 벽시계)이며 예약 칸은 30분 고정입니다.")
    @ApiResponse(responseCode = "200", description = "요일별 운영 일정 7개")
    public HospitalScheduleDtos.Schedule schedule(@Parameter(hidden = true) AccountAuthenticationToken authentication) {
        return schedules.schedule(authentication);
    }

    /** 7개 요일 운영 일정을 한 번에 교체한다. */
    @PutMapping("/schedule")
    @Operation(summary = "병원 운영 일정 변경", description = "월~일 7개 요일을 중복 없이 모두 보내야 하며 전체를 교체합니다. 휴무일은 모든 시각이 null, 진료일은 시작<종료이고 점심시간은 둘 다 생략하거나 진료 시간 안에 있어야 합니다. 이미 잡힌 예약은 자동 취소하지 않으며, 아직 시작하지 않은 확정 예약이 바뀐 진료 시간·점심과 맞지 않으면 409 RESERVATION_CONFLICT로 거부합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "변경 후 요일별 운영 일정"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 요일 누락·중복, 시각 형식·순서 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "RESERVATION_CONFLICT: 바뀐 일정과 맞지 않는 확정 예약이 있음", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalScheduleDtos.Schedule replaceSchedule(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Valid @RequestBody HospitalScheduleDtos.ScheduleUpdate input) {
        return schedules.replaceSchedule(authentication, input);
    }

    /** 기간 안의 임시 휴무를 날짜순으로 조회한다. */
    @GetMapping("/closures")
    @Operation(summary = "임시 휴무 목록", description = "from~to(yyyy-MM-dd, 양 끝 포함, Asia/Seoul) 기간의 소속 병원 임시 휴무를 날짜순으로 반환합니다. 기간은 최대 366일입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "기간 안의 임시 휴무"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: from·to 누락, 형식 오류, from>to, 366일 초과", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalScheduleDtos.ClosureList closures(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Parameter(example = "2026-12-01") @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(example = "2026-12-31") @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return schedules.closures(authentication, from, to);
    }

    /** 하루 단위 임시 휴무를 추가한다. */
    @PostMapping("/closures")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "임시 휴무 추가", description = "오늘(Asia/Seoul) 이후 날짜를 하루 단위로 휴무 지정합니다. 사유는 선택이며 최대 100자입니다. 같은 날짜가 이미 있으면 409입니다. 그날의 확정 예약은 자동 취소하지 않으며, 아직 시작하지 않은 확정 예약이 있으면 409 RESERVATION_CONFLICT로 거부합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "추가된 임시 휴무"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 날짜 누락·형식 오류·지난 날짜, 사유 100자 초과", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "CLOSURE_ALREADY_EXISTS: 같은 날짜에 임시 휴무가 있음 / RESERVATION_CONFLICT: 그날 확정 예약이 있음", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalScheduleDtos.Closure addClosure(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Valid @RequestBody HospitalScheduleDtos.ClosureInput input) {
        return schedules.addClosure(authentication, input);
    }

    /** 소속 병원의 임시 휴무를 삭제한다. */
    @DeleteMapping("/closures/{closureId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "임시 휴무 삭제", description = "소속 병원의 임시 휴무를 삭제합니다. 없거나 다른 병원의 휴무 ID이면 존재 여부를 알리지 않고 404입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "삭제 완료"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: ID 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "CLOSURE_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public void deleteClosure(@Parameter(hidden = true) AccountAuthenticationToken authentication, @PathVariable UUID closureId) {
        schedules.deleteClosure(authentication, closureId);
    }
}
