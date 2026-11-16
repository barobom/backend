package com.barobom.backend.reservation;

import com.barobom.backend.common.ApiError;
import com.barobom.backend.security.AccountAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** 병원 담당자가 소속 병원에 예약한 적 있는 환자와 그 환자의 이 병원 이력을 조회하는 API다. 전체 회원 목록은 제공하지 않는다. */
@RestController
@RequestMapping("/api/v1/hospital/patients")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED·HOSPITAL_APPROVAL_REQUIRED·HOSPITAL_SUSPENDED: 승인·소속이 확인된 ACTIVE 병원 담당자만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 현재 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class HospitalPatientController {
    private final HospitalPatientService patients;

    /** 소속 환자 조회 서비스를 연결한다. */
    public HospitalPatientController(HospitalPatientService patients) { this.patients = patients; }

    /** 이 병원에 예약한 적 있는 환자 목록이다. */
    @GetMapping
    @Operation(summary = "소속 병원의 환자 목록", description = "이 병원에 예약한 적 있는 환자만 최근 예약일 순으로 반환합니다(취소만 있는 환자 포함). keyword는 이름 부분 검색이며 최대 100자, %·_도 일반 문자입니다. "
            + "연락처는 마스킹합니다. reservationCount는 이 병원의 취소 제외 예약 수, isFirstVisit은 이 병원에서 진료 완료된 예약이 없으면 true입니다. page는 0부터, size는 기본 20·최대 50입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "환자 페이지"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 검색어·페이지 오류", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalPatientDtos.Page list(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return patients.list(authentication, keyword, page, size);
    }

    /** 그 환자의 이 병원 예약·진료 이력이다. */
    @GetMapping("/{patientId}/reservations")
    @Operation(summary = "소속 환자의 예약·진료 이력", description = "이 병원에서의 예약만 최근 순으로 반환하며 진료 메모를 포함합니다. 다른 병원의 예약은 포함하지 않습니다. 이 병원에 예약한 적 없는 환자 ID는 404입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "환자 요약과 이력 페이지"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: ID·페이지 형식", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "PATIENT_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalPatientDtos.History history(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID patientId, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return patients.history(authentication, patientId, page, size);
    }
}
