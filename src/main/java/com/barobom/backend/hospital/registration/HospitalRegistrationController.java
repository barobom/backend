package com.barobom.backend.hospital.registration;

import com.barobom.backend.common.ApiError;
import com.barobom.backend.security.AccountAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** 공개 병원 가입 신청과 로그인한 본인의 신청 상태 조회를 제공한다. */
@RestController
@RequestMapping("/api/v1/hospital-applications")
public class HospitalRegistrationController {
    private final HospitalRegistrationService registrations;

    /** 병원 가입 신청과 본인 조회 기능을 연결한다. */
    public HospitalRegistrationController(HospitalRegistrationService registrations) { this.registrations = registrations; }

    /** 병원 가입 화면에서 사용할 세 필수 동의의 현재 버전을 조회한다. */
    @GetMapping("/policy")
    @Operation(summary = "병원 가입 동의 버전 조회", description = "로그인 없이 조회합니다. 안내 본문은 프론트에서 표시하며 반환된 세 버전을 가입 신청에 전달합니다.")
    public HospitalRegistrationDtos.Policy policy() { return registrations.policy(); }

    /** 담당자·병원·요일별 운영 일정을 한 번에 받아 승인 대기로 접수한다. */
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "병원 가입 신청", description = "로그인 없이 account, hospital, hospitalInfoAgreement, operatingHours를 제출합니다. account는 담당자 계정이며 두 공통 필수 동의도 포함합니다. 월=1~일=7 일정을 한 번씩 보내고 휴무일의 시간은 모두 null로 보냅니다. 계정·신청·일정은 함께 저장하며 권한은 HOSPITAL_ADMIN, 상태는 PENDING, hospitalId는 null입니다. 실제 병원 생성·승인은 다음 단계입니다. 주소만 저장하며 좌표 변환, 전화·이메일 인증, 결과 메일 발송은 하지 않습니다.")
    @ApiResponses({@ApiResponse(responseCode = "201", description = "가입 신청 접수, 로그인은 별도"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST / AGREEMENT_VERSION_MISMATCH", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "EMAIL_EXISTS / HOSPITAL_ALREADY_REGISTERED", content = @Content(schema = @Schema(implementation = ApiError.class)))})
    public HospitalRegistrationDtos.Application submit(@Valid @RequestBody HospitalRegistrationDtos.Submit input) {
        return registrations.submit(input);
    }

    /** 승인 대기·반려 병원을 포함해 로그인한 본인의 신청만 조회한다. */
    @GetMapping("/me")
    @Operation(summary = "내 병원 가입 신청 조회", description = "공통 로그인 후 호출합니다. 승인 대기·반려 상태에도 본인 신청과 반려 사유를 조회할 수 있습니다. 계정·신청 ID를 입력받지 않으며 타인 신청은 조회할 수 없습니다.")
    @SecurityRequirement(name = "bearerAuth")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "본인 신청과 현재 심사 결과"),
        @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "403", description = "ACCESS_DENIED: 환자·플랫폼 관리자", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "APPLICATION_NOT_FOUND", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 계정 상태 조회 장애, 토큰을 유지하고 재시도", content = @Content(schema = @Schema(implementation = ApiError.class)))})
    public HospitalRegistrationDtos.Application own(@Parameter(hidden = true) AccountAuthenticationToken authentication) {
        return registrations.own(authentication.getAccount());
    }
}
