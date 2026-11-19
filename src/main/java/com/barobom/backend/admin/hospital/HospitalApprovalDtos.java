package com.barobom.backend.admin.hospital;

import com.barobom.backend.hospital.registration.*;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 관리자 승인 화면의 목록·상세·심사 결과만 전달하며 계정 비밀번호·동의 기록은 제외한다. */
public final class HospitalApprovalDtos {
    /** 응답을 모은 클래스이므로 직접 생성하지 않는다. */
    private HospitalApprovalDtos() { }

    /** 탭과 사이드바 배지에서 사용할 상태별 전체 신청 건수다. */
    public record Summary(long pendingCount, long approvedCount, long rejectedCount) { }

    /** 목록에 표시하는 최소 신청 정보이며 연락처·이메일은 포함하지 않는다. */
    public record Item(UUID id, String hospitalName, String departmentCode, String applicantName,
            Instant submittedAt, HospitalApplicationStatus status) { }

    /** 0부터 시작하는 페이지 정보와 선택한 상태의 전체 건수를 전달한다. */
    public record ApplicationPage(List<Item> items, int page, int size, long totalElements, int totalPages, boolean hasNext) { }

    /** 상세 패널의 담당자 정보이며 휴대전화는 서버에서 마스킹한다. */
    @Schema(name = "AdminHospitalApplicationApplicant")
    public record Applicant(UUID id, String name, String email,
            @Schema(nullable = true, example = "010-****-0000", description = "기존 미입력·지원 형식 외 연락처는 null") String maskedPhoneNumber) { }

    /** 신청 당시 병원·일정과 현재 심사 결과를 함께 표시한다. */
    public record Detail(UUID id, HospitalApplicationStatus status, Applicant applicant,
            HospitalRegistrationDtos.HospitalInput hospital, List<HospitalRegistrationDtos.DayHours> operatingHours,
            Instant submittedAt, @Schema(nullable = true) Instant reviewedAt,
            @Schema(nullable = true) UUID reviewedBy, @Schema(nullable = true) String rejectionReason,
            @Schema(nullable = true, description = "승인 때 생성된 병원 ID이며 현재 접근 권한과는 별개") UUID approvedHospitalId) { }

    /** 반려할 때 필수로 받는 1~500자의 사유다. */
    public record Rejection(@NotBlank @Size(max = 500) String rejectionReason) {
        /** 공백만 있는 사유를 막고 안내 문구의 앞뒤 공백을 제거한다. */
        public Rejection { rejectionReason = rejectionReason == null ? null : rejectionReason.strip(); }
    }

    /** 반려 취소 후 목록을 갱신할 신청 ID와 승인 대기 상태를 전달한다. */
    @Schema(name = "HospitalRejectionCancellationResult", description = "반려 취소로 승인 대기로 돌아간 신청")
    public record RejectionCancellationResult(UUID id,
            @Schema(description = "반려 취소 성공 시 PENDING") HospitalApplicationStatus status) { }

    /** 승인·반려 후 목록과 상세 화면을 갱신할 심사 결과다. */
    public record ReviewResult(UUID id, HospitalApplicationStatus status, UUID reviewedBy, Instant reviewedAt,
            @Schema(nullable = true) String rejectionReason, @Schema(nullable = true) UUID approvedHospitalId) {
        /** 서버에서 저장한 심사 결과만 응답하며 클라이언트가 보낸 검토자·시각은 사용하지 않는다. */
        public static ReviewResult from(HospitalSignupApplication application) {
            return new ReviewResult(application.getId(), application.getStatus(), application.getReviewedBy(),
                    application.getReviewedAt(), application.getRejectionReason(), application.getApprovedHospitalId());
        }
    }
}
