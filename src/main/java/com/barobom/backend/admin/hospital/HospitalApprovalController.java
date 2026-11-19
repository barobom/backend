package com.barobom.backend.admin.hospital;

import com.barobom.backend.common.ApiError;
import com.barobom.backend.hospital.registration.HospitalApplicationStatus;
import com.barobom.backend.security.AccountAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** 플랫폼 관리자만 병원 가입 신청을 조회하고 승인·반려·반려 취소하도록 제공한다. */
@RestController
@RequestMapping("/api/v1/admin/hospital-applications")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED: SYSTEM_ADMIN만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class HospitalApprovalController {
    private final HospitalApprovalService approvals;

    /** 관리자 조회·심사 기능을 연결한다. */
    public HospitalApprovalController(HospitalApprovalService approvals) { this.approvals = approvals; }

    /** 상태 탭과 사이드바 배지의 전체 신청 건수를 조회한다. */
    @GetMapping("/summary")
    @Operation(summary = "관리자 병원 신청 상태별 건수", description = "페이지와 관계없는 전체 승인 대기·승인 완료·반려 건수를 반환합니다.")
    @ApiResponse(responseCode = "200", description = "상태별 전체 신청 건수")
    public HospitalApprovalDtos.Summary summary(@Parameter(hidden = true) AccountAuthenticationToken authentication) {
        return approvals.summary(authentication.getAccount());
    }

    /** 선택한 상태의 신청 목록을 최신 접수 순서로 조회한다. */
    @GetMapping
    @Operation(summary = "관리자 병원 신청 목록", description = "기본 상태는 PENDING입니다. page는 0부터, size는 기본 20·최대 50입니다. 최신 접수 순이며 이메일·연락처는 목록에 포함하지 않습니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "선택한 상태의 신청 목록과 페이지 정보"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 상태·페이지 오류", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalApprovalDtos.ApplicationPage list(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @RequestParam(defaultValue = "PENDING") HospitalApplicationStatus status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return approvals.list(authentication.getAccount(), status, page, size);
    }

    /** 선택한 신청의 병원·담당자·운영 일정과 현재 심사 결과를 조회한다. */
    @GetMapping("/{id}")
    @Operation(summary = "관리자 병원 신청 상세", description = "신청 당시 정보를 반환합니다. 담당자 휴대전화는 마스킹하며 비밀번호·동의 기록은 포함하지 않습니다. approvedHospitalId는 승인 때 생성된 병원 ID입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "신청 상세와 마스킹한 담당자 연락처"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 신청 ID 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "APPLICATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalApprovalDtos.Detail detail(@Parameter(hidden = true) AccountAuthenticationToken authentication, @PathVariable UUID id) {
        return approvals.detail(authentication.getAccount(), id);
    }

    /** 미처리 신청을 승인하고 실제 병원·운영 일정·담당자 소속을 함께 만든다. */
    @PostMapping("/{id}/approve")
    @Operation(summary = "관리자 병원 가입 승인", description = "요청 본문 없이 호출합니다. PENDING만 승인하며 서버의 관리자 ID·시각을 기록합니다. 병원·일정·계정 연결·심사 결과가 함께 저장되고 하나라도 실패하면 모두 롤백됩니다. 결과 메일은 발송하지 않습니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "승인 결과와 생성된 병원 ID"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 신청 ID 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "APPLICATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "APPLICATION_ALREADY_REVIEWED / HOSPITAL_ALREADY_REGISTERED / APPLICANT_STATE_CONFLICT / APPLICATION_SCHEDULE_INCOMPLETE", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalApprovalDtos.ReviewResult approve(@Parameter(hidden = true) AccountAuthenticationToken authentication, @PathVariable UUID id) {
        return approvals.approve(authentication.getAccount(), id);
    }

    /** 필수 반려 사유와 함께 미처리 신청을 반려한다. */
    @PostMapping("/{id}/reject")
    @Operation(summary = "관리자 병원 가입 반려", description = "rejectionReason을 1~500자로 보냅니다. PENDING만 반려하고 검토자·시각은 서버에서 기록합니다. 병원이나 계정 소속은 생성하지 않고 신청자가 본인 조회로 사유를 확인합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "반려 결과와 사유"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 반려 사유 누락·형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "APPLICATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "APPLICATION_ALREADY_REVIEWED", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalApprovalDtos.ReviewResult reject(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID id, @Valid @RequestBody HospitalApprovalDtos.Rejection input) {
        return approvals.reject(authentication.getAccount(), id, input);
    }

    /** 반려된 가입 신청을 같은 신청 ID의 승인 대기로 되돌린다. */
    @PostMapping("/{id}/cancel-rejection")
    @Operation(summary = "관리자 병원 가입 반려 취소", description = "요청 본문 없이 가입 신청 UUID로 호출합니다. REJECTED만 PENDING으로 돌리고 반려 사유·심사자·심사일을 함께 초기화합니다. 최초 신청일·신청 정보·계정·일정은 유지하며 기존 반려 이력은 별도로 보관하지 않습니다. 성공 후 목록·상태별 건수·상세를 다시 조회합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "신청 ID와 승인 대기 상태(PENDING)"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 가입 신청 UUID 형식 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "APPLICATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "APPLICATION_NOT_REJECTED: 승인 대기·승인 완료 또는 이미 반려 취소된 신청", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalApprovalDtos.RejectionCancellationResult cancelRejection(
            @Parameter(hidden = true) AccountAuthenticationToken authentication, @PathVariable UUID id) {
        return approvals.cancelRejection(authentication.getAccount(), id);
    }
}
