package com.barobom.backend.hospital.registration;

import com.barobom.backend.auth.AuthDtos;
import com.barobom.backend.hospital.DepartmentCode;
import com.barobom.backend.hospital.HospitalInformation;
import com.barobom.backend.hospital.WeeklyHoursValidator;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/** 병원 가입 신청과 본인 신청 조회에 필요한 입력·응답만 정의한다. */
public final class HospitalRegistrationDtos {
    private static final String TIME_PATTERN = "^(?:[01][0-9]|2[0-3]):[0-5][0-9]$";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private HospitalRegistrationDtos() { }

    /** 피그마의 정보 입력과 운영 일정 입력을 마지막 단계에서 한 번에 제출한다. */
    public record Submit(@NotNull @Valid AuthDtos.Signup account,
            @NotNull @Valid HospitalSignupInput hospital,
            @NotNull @Valid InfoAgreement hospitalInfoAgreement,
            @NotNull @Size(min = 7, max = 7) List<@NotNull @Valid DayHours> operatingHours) { }

    /** 새 가입 요청은 정해진 진료과만 받고, 기존 신청 조회와 별도 문서 모델을 사용한다. */
    public record HospitalSignupInput(@NotBlank @Size(max = 100) String name,
            @Schema(example = "INTERNAL_MEDICINE", description = "허용된 10개 진료과 코드 중 하나. 영문 대문자 코드를 문자열로 전송")
            @NotNull DepartmentCode departmentCode,
            @Schema(example = "000-00-00000", description = "숫자 10자리 또는 000-00-00000 형식. 실사업자 확인은 하지 않음")
            @NotBlank @Pattern(regexp = "^(?:[0-9]{10}|[0-9]{3}-[0-9]{2}-[0-9]{5})$") String businessRegistrationNumber,
            @NotBlank @Size(max = 255) String address,
            @Schema(nullable = true, description = "층·호수 등 상세 주소") @Size(max = 100) String addressDetail,
            @Schema(example = "02-000-0000", description = "국내 대표 전화. 숫자 9~12자리 또는 지역번호-국번-번호 형식")
            @NotBlank @Pattern(regexp = "^(?:0[0-9]{8,11}|0[0-9]{1,3}-[0-9]{3,4}-[0-9]{4})$") String phoneNumber,
            @Schema(example = "37.4765000", description = "WGS84 위도. 프론트가 주소 검색으로 변환한 값이며 소수 7자리로 반올림해 저장")
            @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
            @Schema(example = "126.9816000", description = "WGS84 경도. 위도와 같은 규칙")
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude) {
        /** 기존 입력과 같이 표시용 문자열의 앞뒤 공백만 정리한다. */
        public HospitalSignupInput {
            name = strip(name); businessRegistrationNumber = strip(businessRegistrationNumber);
            address = strip(address); addressDetail = strip(addressDetail); phoneNumber = strip(phoneNumber);
        }
    }

    /** 조회는 신청 당시 문자열을 유지해 enum 도입 전에 저장된 다른 진료과 코드도 반환한다. */
    public record HospitalInput(@NotBlank @Size(max = 100) String name,
            @Schema(example = "INTERNAL_MEDICINE", description = "저장된 진료과 코드. 이전 신청은 현재 가입 허용 목록 밖의 코드도 반환할 수 있음")
            @NotBlank @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,29}$") String departmentCode,
            @Schema(example = "000-00-00000", description = "숫자 10자리 또는 000-00-00000 형식. 실사업자 확인은 하지 않음")
            @NotBlank @Pattern(regexp = "^(?:[0-9]{10}|[0-9]{3}-[0-9]{2}-[0-9]{5})$") String businessRegistrationNumber,
            @NotBlank @Size(max = 255) String address,
            @Schema(nullable = true, description = "층·호수 등 상세 주소") @Size(max = 100) String addressDetail,
            @Schema(example = "02-000-0000", description = "국내 대표 전화. 숫자 9~12자리 또는 지역번호-국번-번호 형식")
            @NotBlank @Pattern(regexp = "^(?:0[0-9]{8,11}|0[0-9]{1,3}-[0-9]{3,4}-[0-9]{4})$") String phoneNumber,
            @Schema(example = "37.4765000", description = "WGS84 위도. 프론트가 주소 검색(카카오)으로 변환한 값이며 소수 7자리로 반올림해 저장. "
                    + "신청에 필수이고, 좌표 저장 기능 이전의 신청 조회 응답에서만 null")
            @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
            @Schema(example = "126.9816000", description = "WGS84 경도. 위도와 같은 규칙")
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude) {
        /** 표시용 입력의 앞뒤 공백만 정리하고 번호의 하이픈은 저장 단계에서 제거한다. */
        public HospitalInput {
            name = strip(name); departmentCode = strip(departmentCode);
            businessRegistrationNumber = strip(businessRegistrationNumber);
            address = strip(address); addressDetail = strip(addressDetail); phoneNumber = strip(phoneNumber);
        }

        /** 신청 당시 저장한 병원 정보를 응답으로 변환한다. */
        public static HospitalInput from(HospitalInformation information) {
            return new HospitalInput(information.getName(), information.getDepartmentCode(),
                    information.getBusinessRegistrationNumber(), information.getAddress(),
                    information.getAddressDetail(), information.getPhoneNumber(),
                    information.getLatitude() == null ? null : information.getLatitude().doubleValue(),
                    information.getLongitude() == null ? null : information.getLongitude().doubleValue());
        }
    }

    /** 병원 정보 확인·활용에 대한 별도 필수 동의다. 동의 시각은 서버가 기록한다. */
    public record InfoAgreement(
            @Schema(description = "필수 병원 정보 확인·활용 동의. true여야 신청 가능", example = "true")
            @NotNull @AssertTrue Boolean agreed,
            @Schema(example = "v1") @NotBlank @Size(max = 30) String version) { }

    /** 월=1~일=7의 진료 시간과 선택한 점심시간 또는 정기 휴무다. */
    public record DayHours(@NotNull @Min(1) @Max(7) Integer dayOfWeek, @NotNull Boolean closed,
            @Schema(nullable = true, example = "09:00", description = "HH:mm. 휴무일에는 null") @Pattern(regexp = TIME_PATTERN) String openTime,
            @Schema(nullable = true, example = "18:30", description = "HH:mm. 휴무일에는 null") @Pattern(regexp = TIME_PATTERN) String closeTime,
            @Schema(nullable = true, example = "13:00", description = "점심시간이 없으면 두 값 모두 null") @Pattern(regexp = TIME_PATTERN) String breakStart,
            @Schema(nullable = true, example = "14:00") @Pattern(regexp = TIME_PATTERN) String breakEnd) implements WeeklyHoursValidator.Day {
        /** 저장된 신청 일정을 프론트가 사용한 HH:mm 형식으로 반환한다. */
        public static DayHours from(HospitalApplicationHours schedule) {
            var hours = schedule.getHours();
            return new DayHours(schedule.getId().getDayOfWeek(), hours.isClosed(),
                    hours.getOpenTime() == null ? null : hours.getOpenTime().format(TIME_FORMAT),
                    hours.getCloseTime() == null ? null : hours.getCloseTime().format(TIME_FORMAT),
                    hours.getBreakStart() == null ? null : hours.getBreakStart().format(TIME_FORMAT),
                    hours.getBreakEnd() == null ? null : hours.getBreakEnd().format(TIME_FORMAT));
        }
    }

    /** 병원 가입 화면에서 확인할 세 가지 현재 동의 버전이다. */
    public record Policy(String termsVersion, String privacyVersion, String hospitalInfoAgreementVersion) { }

    /** 비밀번호와 동의 기록을 제외한 본인 담당자 정보다. */
    @Schema(name = "HospitalApplicationApplicant")
    public record Applicant(UUID id, String email, String name, String phoneNumber) { }

    /** 본인의 신청 정보·현재 심사 상태·반려 사유를 제공하며 타인 계정 정보는 포함하지 않는다. */
    public record Application(UUID id, HospitalApplicationStatus status, Applicant applicant, HospitalInput hospital,
            List<DayHours> operatingHours, Instant submittedAt,
            @Schema(nullable = true) Instant reviewedAt,
            @Schema(nullable = true) String rejectionReason,
            @Schema(nullable = true, description = "승인과 계정 소속이 확인된 경우만 제공") UUID hospitalId) { }

    /** 선택 입력의 null을 유지하면서 앞뒤 공백만 제거한다. */
    private static String strip(String value) { return value == null ? null : value.strip(); }
}
