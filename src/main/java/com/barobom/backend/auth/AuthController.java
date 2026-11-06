package com.barobom.backend.auth;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.barobom.backend.common.ApiError;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Patient registration, credential login, and the authenticated user's safe profile. */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;
    public AuthController(AuthService auth) { this.auth = auth; }
    @PostMapping("/signup") @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "환자 자체 회원가입", description = "항상 PATIENT를 생성합니다. 병원 역할 입력은 반영하지 않습니다. 비밀번호는 UTF-8 8~72바이트입니다.")
    @ApiResponses({@ApiResponse(responseCode = "201", description = "가입 완료"),
        @ApiResponse(responseCode = "400", description = "입력 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "409", description = "EMAIL_EXISTS", content = @Content(schema = @Schema(implementation = ApiError.class)))})
    public AuthDtos.Account signup(@Valid @RequestBody AuthDtos.Signup input) { return auth.signup(input); }
    @PostMapping("/login")
    @Operation(summary = "이메일·비밀번호 로그인", description = "Bearer access token을 발급합니다. 유효기간 900초이며 refresh token은 제공하지 않습니다.")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "토큰 발급"),
        @ApiResponse(responseCode = "400", description = "입력 오류", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "401", description = "INVALID_CREDENTIALS", content = @Content(schema = @Schema(implementation = ApiError.class)))})
    public AuthDtos.Token login(@Valid @RequestBody AuthDtos.Login input) { return auth.login(input); }
    @GetMapping("/me")
    @Operation(summary = "현재 인증된 계정 정보")
    @SecurityRequirement(name = "bearerAuth")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "계정 정보"),
        @ApiResponse(responseCode = "401", description = "인증 없음·만료·유효하지 않은 계정", content = @Content(schema = @Schema(implementation = ApiError.class)))})
    public AuthDtos.Account me(@AuthenticationPrincipal Jwt jwt) { return auth.current(jwt.getSubject()); }
}
