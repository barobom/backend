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
    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "name", column = @Column(name = "hospital_name", nullable = false, length = 100)),
        @AttributeOverride(name = "phoneNumber", column = @Column(name = "hospital_phone_number", nullable = false, length = 20))
    })
    private HospitalInformation information;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private HospitalApplicationStatus status;
    @Column(name = "rejection_reason", length = 500) private String rejectionReason;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "reviewed_by", length = 36) private UUID reviewedBy;
    @Column(name = "reviewed_at") private Instant reviewedAt;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "approved_hospital_id", length = 36) private UUID approvedHospitalId;
    @Column(name = "hospital_info_agreement_version", nullable = false, length = 30) private String hospitalInfoAgreementVersion;
    @Column(name = "hospital_info_agreed_at", nullable = false) private Instant hospitalInfoAgreedAt;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected HospitalSignupApplication() { }
    public static HospitalSignupApplication submit(UUID applicantAccountId, HospitalInformation information,
            String hospitalInfoAgreementVersion, Instant hospitalInfoAgreedAt) {
        HospitalSignupApplication application = new HospitalSignupApplication();
        application.id = UUID.randomUUID();
        application.applicantAccountId = applicantAccountId;
        application.information = information;
        application.status = HospitalApplicationStatus.PENDING;
        application.hospitalInfoAgreementVersion = hospitalInfoAgreementVersion;
        application.hospitalInfoAgreedAt = hospitalInfoAgreedAt;
        return application;
    }
    public UUID getId() { return id; }
    public UUID getApplicantAccountId() { return applicantAccountId; }
    public HospitalInformation getInformation() { return information; }
    public HospitalApplicationStatus getStatus() { return status; }
    public String getRejectionReason() { return rejectionReason; }
    public UUID getReviewedBy() { return reviewedBy; }
    public Instant getReviewedAt() { return reviewedAt; }
    public UUID getApprovedHospitalId() { return approvedHospitalId; }
    public String getHospitalInfoAgreementVersion() { return hospitalInfoAgreementVersion; }
    public Instant getHospitalInfoAgreedAt() { return hospitalInfoAgreedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
