package com.barobom.backend.admin.hospital;

import com.barobom.backend.common.ApiError;
import com.barobom.backend.security.AccountAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** 플랫폼 관리자의 병원 검색·목록·상세 조회와 이용 정지·해제 API를 제공한다. */
@RestController
@RequestMapping("/api/v1/admin/hospitals")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED: SYSTEM_ADMIN만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 현재 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class HospitalManagementController {
    private final HospitalManagementService management;

    /** 관리자 병원 조회·상태 변경 기능을 연결한다. */
    public HospitalManagementController(HospitalManagementService management) { this.management = management; }

    /** 검색어에 맞는 실제 병원의 관리 목록과 전체 건수를 조회한다. */
    @GetMapping
    @Operation(summary = "관리자 병원 검색·목록", description = "keyword는 병원명 부분 검색이며 앞뒤 공백을 제거합니다. 없거나 공백이면 전체, 최대 100자이며 %·_도 일반 문자입니다. 승인된 실제 병원만 ACTIVE·SUSPENDED 모두 이름·ID 순으로 반환합니다. page는 0부터, size는 기본 20·최대 50입니다. totalElements는 검색 결과 전체 건수입니다. todayReservationCount는 Asia/Seoul 오늘 날짜의 취소 제외 예약 수이며 없으면 0입니다. 목록 id로 관리자 병원 상세 API를 호출합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "병원 표 항목과 검색 결과 페이지"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 검색어·페이지 입력 오류", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalManagementDtos.HospitalPage list(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return management.list(authentication.getAccount(), keyword, page, size);
    }

    /** 병원 관리 목록에서 선택한 병원의 현재 정보·담당자·운영 일정을 조회한다. */
    @GetMapping("/{id}")
    @Operation(summary = "관리자 병원 상세 조회", description = "목록의 실제 병원 id(UUID)로 호출합니다. hospital과 operatingHours는 가입 당시 스냅샷이 아닌 현재 정보입니다. "
            + "담당자 manager의 연락처는 maskedPhoneNumber로만 반환합니다. 연결된 신청이나 현재 소속이 없으면 manager=null, 신청 이력이 없으면 signupApplication=null입니다. "
            + "운영 일정이 없는 기존 병원은 operatingHours=[]입니다. status는 ACTIVE·SUSPENDED이며 정지된 병원도 관리자가 조회할 수 있습니다. "
            + "todayReservationCount는 Asia/Seoul 오늘 날짜의 취소 제외 건수로, 없으면 0입니다. 이 API는 데이터를 변경하지 않습니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "현재 병원 정보·담당자·요일별 일정·이용 상태"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 병원 ID가 UUID 형식이 아님", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "HOSPITAL_NOT_FOUND: 실제 병원이 없음", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalManagementDtos.Detail detail(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Parameter(description = "목록의 병원 id. 가입 신청 id와 다름") @PathVariable UUID id) {
        return management.detail(authentication.getAccount(), id);
    }

    /** 승인 상태와 신청 기록을 유지하면서 병원의 서비스 이용만 정지하거나 해제한다. */
    @PatchMapping("/{id}/status")
    @Operation(summary = "관리자 병원 이용 정지·해제", description = "status=SUSPENDED로 정지, ACTIVE로 해제합니다. 같은 상태를 반복 요청하면 200과 기존 처리 기록을 반환합니다. 처리자·시각은 서버에서 기록하고 동시 요청은 병원별로 순서대로 처리합니다. 정지 후 다음 인증 요청부터 기존 토큰도 병원 관리 API에서 403 HOSPITAL_SUSPENDED를 받습니다. 로그인·내 정보·본인 신청 조회는 유지합니다. 이미 진행 중인 요청을 취소하지는 않습니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "현재 이용 상태와 마지막 변경 기록"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 상태 누락·잘못된 값·ID 형식", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "HOSPITAL_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalManagementDtos.StatusResult changeStatus(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID id, @Valid @RequestBody HospitalManagementDtos.StatusChange input) {
        return management.changeStatus(authentication.getAccount(), id, input);
    }
}
