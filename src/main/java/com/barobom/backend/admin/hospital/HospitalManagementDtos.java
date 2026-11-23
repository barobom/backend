package com.barobom.backend.admin.hospital;

import com.barobom.backend.hospital.*;
import com.barobom.backend.auth.UserAccount;
import com.barobom.backend.common.ContactMasking;
import com.barobom.backend.hospital.registration.HospitalSignupApplication;
import com.barobom.backend.hospital.schedule.HospitalScheduleDtos;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** 관리자 병원 관리 화면에 필요한 공개 병원 정보와 상태 변경 요청·결과를 정의한다. */
public final class HospitalManagementDtos {
    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private HospitalManagementDtos() { }

    /** 병원 관리 표의 한 행이며 담당자 개인정보나 사업자 번호는 포함하지 않는다. */
    @Schema(name = "ManagedHospital")
    public record Item(UUID id, String hospitalName, String departmentCode, String address,
            @Schema(nullable = true) String addressDetail, String phoneNumber,
            @Schema(example = "3", description = "Asia/Seoul 오늘 날짜의 취소 제외 예약 수. 예약이 없으면 0") long todayReservationCount,
            HospitalStatus status) {
        /** 실제 병원의 최신 정보와 오늘 예약 수로 표 항목을 만든다. */
        public static Item from(Hospital hospital, long todayReservationCount) {
            var info = hospital.getInformation();
            return new Item(hospital.getId(), info.getName(), info.getDepartmentCode(), info.getAddress(),
                    info.getAddressDetail(), info.getPhoneNumber(), todayReservationCount, hospital.getStatus());
        }
    }

    /** 검색 조건에 맞는 전체 건수와 0부터 시작하는 페이지를 전달한다. */
    public record HospitalPage(List<Item> items, int page, int size, long totalElements, int totalPages, boolean hasNext) { }

    /** 실제 병원의 현재 정보이며 가입 신청 당시의 스냅샷과 구분한다. */
    @Schema(name = "ManagedHospitalInformation")
    public record Information(String name, String departmentCode, String businessRegistrationNumber,
            String address, @Schema(nullable = true) String addressDetail, String phoneNumber,
            @Schema(nullable = true, description = "좌표 저장 전 기존 병원은 null") BigDecimal latitude,
            @Schema(nullable = true) BigDecimal longitude) {
        /** 저장된 현재 병원 정보만 상세 응답으로 옮긴다. */
        public static Information from(HospitalInformation information) {
            return new Information(information.getName(), information.getDepartmentCode(), information.getBusinessRegistrationNumber(),
                    information.getAddress(), information.getAddressDetail(), information.getPhoneNumber(),
                    information.getLatitude(), information.getLongitude());
        }
    }

    /** 해당 병원의 가입 담당자이며 휴대전화 원문·비밀번호·동의 기록은 전달하지 않는다. */
    @Schema(name = "ManagedHospitalManager")
    public record Manager(UUID id, String name, String email,
            @Schema(nullable = true, example = "010-****-0000", description = "미입력·지원하지 않는 연락처는 null") String maskedPhoneNumber) {
        /** 현재 담당자 계정의 이름·이메일과 마스킹한 연락처만 반환한다. */
        public static Manager from(UserAccount account) {
            return new Manager(account.getId(), account.getName(), account.getEmail(), ContactMasking.phone(account.getPhoneNumber()));
        }
    }

    /** 상세 화면에서 신청일과 승인일을 표시할 가입 신청 연결 정보다. */
    @Schema(name = "ManagedHospitalSignup")
    public record Signup(UUID id, Instant submittedAt, Instant approvedAt, UUID approvedBy) {
        /** 승인된 신청의 식별자와 서버에서 기록한 심사 일시·관리자를 반환한다. */
        public static Signup from(HospitalSignupApplication application) {
            return new Signup(application.getId(), application.getCreatedAt(), application.getReviewedAt(), application.getReviewedBy());
        }
    }

    /** 병원 관리에서 선택한 실제 병원의 현재 정보·담당자·운영 일정·상태를 전달한다. */
    @Schema(name = "ManagedHospitalDetail")
    public record Detail(UUID id,
            @Schema(description = "현재 이용 상태 ACTIVE·SUSPENDED. 가입 심사 상태와 별개") HospitalStatus status,
            Information hospital,
            @Schema(nullable = true, description = "연결된 가입 신청 또는 현재 소속이 확인되지 않으면 null") Manager manager,
            @Schema(description = "현재 월=1~일=7 일정. 운영 일정이 없는 기존 병원은 빈 배열") List<HospitalScheduleDtos.Day> operatingHours,
            @Schema(example = "Asia/Seoul") String timezone,
            @Schema(description = "Asia/Seoul 오늘 날짜의 취소 제외 예약 수. 없으면 0") long todayReservationCount,
            @Schema(nullable = true, description = "가입 신청을 거치지 않은 기존 병원은 null") Signup signupApplication,
            Instant createdAt, Instant updatedAt,
            @Schema(nullable = true) UUID statusChangedBy, @Schema(nullable = true) Instant statusChangedAt) { }

    /** ACTIVE는 이용 정지 해제, SUSPENDED는 이용 정지 요청이다. */
    public record StatusChange(@NotNull HospitalStatus status) { }

    /** 마지막 상태 변경 결과만 전달하며 전체 이력 기능은 제공하지 않는다. */
    public record StatusResult(UUID id, HospitalStatus status,
            @Schema(nullable = true, description = "한 번도 정지·해제하지 않은 병원은 null") UUID statusChangedBy,
            @Schema(nullable = true) Instant statusChangedAt) {
        /** DB에 저장된 실제 상태와 서버 처리자·시각을 응답한다. */
        public static StatusResult from(Hospital hospital) {
            return new StatusResult(hospital.getId(), hospital.getStatus(), hospital.getStatusChangedBy(), hospital.getStatusChangedAt());
        }
    }
}
