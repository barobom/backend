package com.barobom.backend.hospital.registration;

import com.barobom.backend.hospital.HospitalInformation;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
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
