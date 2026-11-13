package com.barobom.backend.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import com.barobom.backend.hospital.registration.HospitalApplicationStatus;
import com.barobom.backend.hospital.HospitalStatus;

/** 가입·로그인 요청과 화면 이동에 필요한 응답을 정의하며 비밀번호 해시는 노출하지 않는다. */
public final class AuthDtos {
    /** DTO를 담는 클래스이므로 직접 생성하지 않는다. */
    private AuthDtos() { }
    /** 환자·병원 가입에 공통으로 사용하는 계정 정보와 필수 동의다. 권한은 서버가 정한다. */
    public record Signup(@NotBlank @Email @Size(max = 254) String email,
            @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY) @NotBlank @Size(min = 8, max = 72) String password,
            @NotBlank @Size(max = 50) String name,
            @Schema(description = "국내 휴대전화. 숫자 11자리 또는 010-0000-0000 형식", example = "010-0000-0000")
            @NotBlank @Pattern(regexp = "^(?:010[0-9]{8}|010-[0-9]{4}-[0-9]{4})$") String phoneNumber,
            @NotNull @Valid Agreements agreements) {
        /** 표시용 입력의 앞뒤 공백만 제거하며 비밀번호는 변경하지 않는다. */
        public Signup {
            email = email == null ? null : email.strip();
            name = name == null ? null : name.strip();
            phoneNumber = phoneNumber == null ? null : phoneNumber.strip();
        }
    }
    /** 필수 동의 여부와 사용자가 확인한 안내 버전이다. 동의 시각은 서버에서 기록한다. */
    public record Agreements(
            @Schema(description = "필수 이용약관 동의. true여야 가입 가능", example = "true") @NotNull @AssertTrue Boolean termsAgreed,
            @Schema(example = "v1") @NotBlank @Size(max = 30) String termsVersion,
            @Schema(description = "필수 개인정보 수집·이용 동의. true여야 가입 가능", example = "true") @NotNull @AssertTrue Boolean privacyAgreed,
            @Schema(example = "v1") @NotBlank @Size(max = 30) String privacyVersion) { }
    /** 프론트가 가입 전에 확인할 현재 이용약관·개인정보 안내 버전이다. */
    public record SignupPolicy(String termsVersion, String privacyVersion) { }
    /** 환자·병원·관리자가 공통으로 사용하는 로그인 요청이다. */
    public record Login(@NotBlank @Email @Size(max = 254) String email,
            @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY) @NotBlank @Size(max = 72) String password) { }
    /** 현재 계정 정보와 DB에서 확인한 병원 승인 상태를 전달한다. */
    public record Account(UUID id, String email, String name,
            @Schema(nullable = true, description = "기존 미입력 계정은 null") String phoneNumber, Role role,
            @Schema(description = "회원 이용 상태. 환자 정지 시 SUSPENDED, 그 외 ACTIVE") AccountStatus accountStatus,
            @Schema(nullable = true, description = "승인과 소속이 확인된 병원 ID. 그 외에는 null") UUID hospitalId,
            @Schema(nullable = true, description = "병원 가입 심사 상태. 환자·관리자 또는 신청이 없으면 null")
            HospitalApplicationStatus approvalStatus,
            @Schema(nullable = true, description = "승인과 소속이 확인된 병원의 이용 상태. 그 외에는 null") HospitalStatus hospitalStatus) {
        /** 비밀번호를 제외한 계정 정보와 확인된 병원 상태를 응답으로 변환한다. */
        public static Account from(UserAccount account, HospitalApplicationStatus approvalStatus, UUID hospitalId, HospitalStatus hospitalStatus) {
            return new Account(account.getId(), account.getEmail(), account.getName(), account.getPhoneNumber(),
                    account.getRole(), account.getStatus(), hospitalId, approvalStatus, hospitalStatus);
        }
        /** 병원 역할·승인·소속·이용 가능 상태가 모두 확인됐는지 반환한다. */
        public boolean canAccessHospital() {
            return accountStatus == AccountStatus.ACTIVE && role == Role.HOSPITAL_ADMIN && approvalStatus == HospitalApplicationStatus.APPROVED && hospitalId != null && hospitalStatus == HospitalStatus.ACTIVE;
        }
    }
    /** 로그인 토큰과 프론트의 페이지 이동에 필요한 권한·승인 상태를 전달한다. */
    public record Token(String accessToken, String tokenType, long expiresIn, Role role,
            @Schema(description = "회원 이용 상태. 정지 환자는 안내 화면으로 이동") AccountStatus accountStatus,
            @Schema(nullable = true) HospitalApplicationStatus approvalStatus,
            @Schema(nullable = true) UUID hospitalId,
            @Schema(nullable = true, description = "병원 이용 상태. 승인·소속 확인 전이나 다른 역할은 null") HospitalStatus hospitalStatus) { }
}
