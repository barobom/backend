package com.barobom.backend.admin.patient;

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

/** 관리자 회원 관리 화면의 환자 검색·목록·이용 정지·해제 API를 제공한다. */
@RestController
@RequestMapping("/api/v1/admin/patients")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED / ACCOUNT_SUSPENDED: SYSTEM_ADMIN만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 현재 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class PatientManagementController {
    private final PatientManagementService management;

    /** 관리자 환자 목록·상태 변경 기능을 연결한다. */
    public PatientManagementController(PatientManagementService management) { this.management = management; }

    /** 이름 또는 이메일로 환자만 검색하고 마스킹한 연락처와 페이지 정보를 조회한다. */
    @GetMapping
    @Operation(summary = "관리자 환자 검색·목록", description = "keyword는 이름 또는 이메일 부분 검색입니다. 앞뒤 공백을 제거하며 이메일은 대소문자 구분 없이 검색합니다. 없거나 공백이면 전체 환자이고 최대 254자입니다. %·_·!는 일반 문자입니다. 병원·관리자 계정은 제외하고 ACTIVE·SUSPENDED 환자를 최근 가입일·ID 내림차순으로 반환합니다. page는 0부터, size는 기본 20·최대 50입니다. 이메일·휴대전화는 마스킹하며 예약 기능 구현 전 reservationCount는 null입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "마스킹한 환자 목록과 검색 결과 전체 건수"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 검색어·페이지 입력 오류", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public PatientManagementDtos.PatientPage list(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return management.list(authentication.getAccount(), keyword, page, size);
    }

    /** 환자 계정의 이용 상태만 변경하며 병원 담당자·관리자는 변경하지 않는다. */
    @PatchMapping("/{id}/status")
    @Operation(summary = "관리자 환자 이용 정지·해제", description = "status=SUSPENDED로 정지, ACTIVE로 해제합니다. 대상이 없거나 환자가 아니면 404 PATIENT_NOT_FOUND입니다. 같은 상태 재요청은 200과 기존 처리 기록을 반환하고 처리자·시각은 서버가 결정합니다. 동시 요청은 환자별로 순서대로 처리합니다. 정지된 환자는 다음 요청부터 기존 토큰으로도 업무 경로에서 403 ACCOUNT_SUSPENDED를 받습니다. 로그인·내 정보 조회는 가능하며 이미 진행 중인 요청을 취소하지 않습니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "현재 상태와 마지막 처리자·시각"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 상태 누락·오타·UUID 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "PATIENT_NOT_FOUND: 환자 회원 없음", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public PatientManagementDtos.StatusResult changeStatus(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID id, @Valid @RequestBody PatientManagementDtos.StatusChange input) {
        return management.changeStatus(authentication.getAccount(), id, input);
    }
}
