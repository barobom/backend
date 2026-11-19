package com.barobom.backend.hospital.registration;

import com.barobom.backend.hospital.HospitalInformation;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import java.util.Objects;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/** 신청 시점의 병원 정보와 심사 결과를 보관하며 비밀번호는 계정에만 저장한다. */
@Entity
@Table(name = "hospital_signup_applications", schema = "barobom")
public class HospitalSignupApplication {
    @Id @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 36) private UUID id;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "applicant_account_id", nullable = false, unique = true, length = 36) private UUID applicantAccountId;
    // 공통 병원 정보 값을 신청 테이블의 컬럼명에 맞춰 저장한다.
    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "name", column = @Column(name = "hospital_name", nullable = false, length = 100)),
        @AttributeOverride(name = "phoneNumber", column = @Column(name = "hospital_phone_number", nullable = false, length = 20))
    })
    private HospitalInformation information;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private HospitalApplicationStatus status;
    // 심사 전에는 검토자·시각·반려 사유·승인 병원이 모두 NULL이다.
    @Column(name = "rejection_reason", length = 500) private String rejectionReason;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "reviewed_by", length = 36) private UUID reviewedBy;
    @Column(name = "reviewed_at") private Instant reviewedAt;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "approved_hospital_id", length = 36) private UUID approvedHospitalId;
    @Column(name = "hospital_info_agreement_version", nullable = false, length = 30) private String hospitalInfoAgreementVersion;
    @Column(name = "hospital_info_agreed_at", nullable = false) private Instant hospitalInfoAgreedAt;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    /** JPA가 저장된 신청서를 복원할 때 사용하는 기본 생성자다. */
    protected HospitalSignupApplication() { }
    /** 신청자·병원 정보·동의 기록으로 승인 대기 신청서를 생성한다. */
    public static HospitalSignupApplication submit(UUID applicantAccountId, HospitalInformation information,
            String hospitalInfoAgreementVersion, Instant hospitalInfoAgreedAt) {
        // 1. 신청 식별자를 만들고 신청자 계정을 연결한다.
        HospitalSignupApplication application = new HospitalSignupApplication();
        application.id = UUID.randomUUID();
        application.applicantAccountId = applicantAccountId;
        // 2. 신청 당시 병원 정보를 보관하고 심사 대기 상태로 시작한다.
        application.information = information;
        application.status = HospitalApplicationStatus.PENDING;
        // 3. 병원 정보 확인·활용 동의 버전과 시각을 기록한다.
        application.hospitalInfoAgreementVersion = hospitalInfoAgreementVersion;
        application.hospitalInfoAgreedAt = hospitalInfoAgreedAt;
        // 4. Repository에 저장할 신청서를 반환한다.
        return application;
    }
    /** 승인 대기 신청에 실제 병원과 서버의 심사 결과를 기록한다. */
    public void approve(UUID reviewerId, UUID hospitalId, Instant reviewedAt) {
        // 1. 한 번 처리한 신청을 다시 심사하지 못하게 한다.
        requirePending();
        // 2. 승인 병원과 서버에서 확인한 검토자·시각을 함께 기록한다.
        this.status = HospitalApplicationStatus.APPROVED;
        this.reviewedBy = Objects.requireNonNull(reviewerId);
        this.reviewedAt = Objects.requireNonNull(reviewedAt);
        this.approvedHospitalId = Objects.requireNonNull(hospitalId);
        this.rejectionReason = null;
    }
    /** 승인 대기 신청을 반려하고 사유·검토자·시각을 기록한다. */
    public void reject(UUID reviewerId, String reason, Instant reviewedAt) {
        // 1. 미처리 신청과 비어 있지 않은 반려 사유인지 확인한다.
        requirePending();
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new IllegalArgumentException("반려 사유는 1~500자여야 합니다.");
        }
        // 2. 실제 병원 연결 없이 심사 결과만 저장한다.
        this.status = HospitalApplicationStatus.REJECTED;
        this.reviewedBy = Objects.requireNonNull(reviewerId);
        this.reviewedAt = Objects.requireNonNull(reviewedAt);
        this.rejectionReason = reason;
        this.approvedHospitalId = null;
    }
    /** 반려 결과를 지우고 같은 신청을 다시 승인 대기로 돌린다. */
    public void cancelRejection() {
        // 1. 반려된 신청만 취소할 수 있으며 승인 완료 신청은 바꾸지 않는다.
        if (status != HospitalApplicationStatus.REJECTED) throw new IllegalStateException("반려된 신청만 취소할 수 있습니다.");
        // 2. 대기 상태의 DB 제약에 맞춰 심사 결과를 함께 비운다. 신청 정보와 최초 신청일은 유지한다.
        this.status = HospitalApplicationStatus.PENDING;
        this.rejectionReason = null;
        this.reviewedBy = null;
        this.reviewedAt = null;
        this.approvedHospitalId = null;
    }
    /** 승인·반려는 대기 상태에서만 처리하고 반려 취소는 별도 메서드에서 처리한다. */
    private void requirePending() {
        if (status != HospitalApplicationStatus.PENDING) throw new IllegalStateException("이미 심사한 신청입니다.");
    }
    /** 가입 신청 ID를 반환한다. */
    public UUID getId() { return id; }
    /** 신청한 담당자 계정 ID를 반환한다. */
    public UUID getApplicantAccountId() { return applicantAccountId; }
    /** 신청 당시 병원 기본 정보와 주소를 반환한다. */
    public HospitalInformation getInformation() { return information; }
    /** 현재 가입 신청의 심사 상태를 반환한다. */
    public HospitalApplicationStatus getStatus() { return status; }
    /** 신청자에게 안내할 반려 사유를 반환한다. */
    public String getRejectionReason() { return rejectionReason; }
    /** 심사를 처리한 플랫폼 관리자 계정 ID를 반환한다. */
    public UUID getReviewedBy() { return reviewedBy; }
    /** 승인 또는 반려 처리 시각을 반환한다. */
    public Instant getReviewedAt() { return reviewedAt; }
    /** 승인 시 생성된 병원 ID를 반환한다. */
    public UUID getApprovedHospitalId() { return approvedHospitalId; }
    /** 동의한 병원 정보 확인·활용 안내 버전을 반환한다. */
    public String getHospitalInfoAgreementVersion() { return hospitalInfoAgreementVersion; }
    /** 병원 정보 확인·활용에 동의한 시각을 반환한다. */
    public Instant getHospitalInfoAgreedAt() { return hospitalInfoAgreedAt; }
    /** 신청 접수 시각을 반환한다. */
    public Instant getCreatedAt() { return createdAt; }
    /** 신청서의 마지막 수정 시각을 반환한다. */
    public Instant getUpdatedAt() { return updatedAt; }
}
