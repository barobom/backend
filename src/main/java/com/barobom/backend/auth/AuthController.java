package com.barobom.backend.auth;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.barobom.backend.common.ApiError;
import org.springframework.http.HttpStatus;
import com.barobom.backend.security.AccountAuthenticationToken;
import org.springframework.web.bind.annotation.*;

/** 환자 가입, 모든 회원의 공통 로그인, 현재 계정 조회 API를 제공한다. */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;
    private final SignupPolicyService signupPolicy;
    /** 가입·로그인 처리 기능을 연결한다. */
    public AuthController(AuthService auth, SignupPolicyService signupPolicy) {
        this.auth = auth;
        this.signupPolicy = signupPolicy;
    }
    /** 가입 전에 동의 화면에서 사용할 현재 안내 버전을 조회한다. */
    @GetMapping("/signup-policy")
    @Operation(summary = "현재 회원가입 동의 버전 조회", description = "동의 화면을 표시하기 전에 조회합니다. 반환한 버전을 가입 요청의 agreements에 함께 전달합니다. 안내 본문은 프론트에서 표시합니다.")
    public AuthDtos.SignupPolicy signupPolicy() { return signupPolicy.current(); }
    /** 입력을 검증한 뒤 환자 계정을 생성한다. */
    @PostMapping("/signup") @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "환자 자체 회원가입", description = "이름·이메일·휴대전화·비밀번호와 필수 동의로 가입합니다. 먼저 signup-policy를 조회하고 두 동의를 true로, 버전은 조회한 값으로 보냅니다. 휴대전화는 010 숫자 11자리 또는 010-0000-0000 형식이며 숫자만 저장합니다. 전화번호·이메일 인증은 없습니다. 권한은 PATIENT로 고정하고 동의 시각은 서버가 기록합니다. 비밀번호는 UTF-8 8~72바이트입니다.")
    @ApiResponses({@ApiResponse(responseCode = "201", description = "가입 완료"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 필수 입력·동의·형식 오류 / AGREEMENT_VERSION_MISMATCH: 현재와 다른 동의 버전", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "EMAIL_EXISTS", content = @Content(schema = @Schema(implementation = ApiError.class)))})
    public AuthDtos.Account signup(@Valid @RequestBody AuthDtos.Signup input) { return auth.signup(input); }
    /** 같은 로그인 요청으로 환자·병원·관리자의 권한과 상태를 반환한다. */
    @PostMapping("/login")
    @Operation(summary = "모든 회원 공통 로그인", description = "이메일·비밀번호로 로그인하고 role, accountStatus, approvalStatus, hospitalId, hospitalStatus를 반환합니다. 이용 정지 환자와 승인 대기·반려·이용 정지 병원도 로그인과 내 정보 조회는 가능하지만 병원 관리 API에는 접근할 수 없습니다. 토큰은 900초 유효하며 재발급 토큰은 제공하지 않습니다.")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "토큰 발급"),
        @ApiResponse(responseCode = "400", description = "입력 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "401", description = "INVALID_CREDENTIALS", content = @Content(schema = @Schema(implementation = ApiError.class)))})
    public AuthDtos.Token login(@Valid @RequestBody AuthDtos.Login input) { return auth.login(input); }
    /** 인증 과정에서 DB로 확인한 현재 회원 정보와 승인 상태를 반환한다. */
    @GetMapping("/me")
    @Operation(summary = "현재 회원 권한과 병원 승인 상태", description = "현재 DB의 회원 정보와 승인·이용 상태를 반환합니다. accountStatus=SUSPENDED인 환자는 이용 정지 안내 화면으로 이동합니다. 환자·관리자는 approvalStatus·hospitalId·hospitalStatus가 null입니다. 병원 ID는 승인된 병원과 현재 소속이 일치하고 실제 병원이 있을 때만 반환합니다. 이용 정지 병원도 확인된 소속 ID와 hospitalStatus=SUSPENDED를 반환하므로 정지 안내 화면을 표시합니다.")
    @SecurityRequirement(name = "bearerAuth")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "계정 정보"),
        @ApiResponse(responseCode = "401", description = "인증 없음·만료·유효하지 않은 계정", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 계정 상태 조회 장애, 토큰을 유지하고 재시도", content = @Content(schema = @Schema(implementation = ApiError.class)))})
    public AuthDtos.Account me(@Parameter(hidden = true) AccountAuthenticationToken authentication) { return authentication.getAccount(); }
}
