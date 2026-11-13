package com.barobom.backend.auth;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.util.UUID;
import java.util.Objects;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/** 공통 로그인 계정을 저장하는 엔티티이며 API 응답으로 직접 노출하지 않는다. */
@Entity
@Table(name = "user_accounts", schema = "barobom")
public class UserAccount {
    @Id @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 36) private UUID id;
    @Column(nullable = false, unique = true, length = 254) private String email;
    @Column(name = "password_hash", nullable = false, length = 100) private String passwordHash;
    @Column(nullable = false, length = 50) private String name;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) private Role role;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private AccountStatus status;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "status_changed_by", length = 36) private UUID statusChangedBy;
    @Column(name = "status_changed_at") private Instant statusChangedAt;
    // 승인 전 병원 계정은 소속이 없으므로 역할만으로 승인 여부를 판단하지 않는다.
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "hospital_id", length = 36) private UUID hospitalId;
    // 기존 계정의 전화번호·동의 정보를 임의로 채우지 않도록 NULL을 허용한다.
    @Column(name = "phone_number", length = 20) private String phoneNumber;
    @Column(name = "terms_version", length = 30) private String termsVersion;
    @Column(name = "terms_agreed_at") private Instant termsAgreedAt;
    @Column(name = "privacy_version", length = 30) private String privacyVersion;
    @Column(name = "privacy_agreed_at") private Instant privacyAgreedAt;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    /** JPA가 저장된 계정을 복원할 때 사용하는 기본 생성자다. */
    protected UserAccount() { }
    /** 연락처와 서버에서 확인한 동의 정보를 가진 환자 계정을 생성한다. */
    public static UserAccount patient(String email, String passwordHash, String name, String phoneNumber,
            String termsVersion, String privacyVersion, Instant agreedAt) {
        // 1. 가입 요청으로 병원·관리자 권한을 얻지 못하도록 환자로 고정한다.
        UserAccount account = create(email, passwordHash, name, Role.PATIENT);
        // 2. 신규 환자의 연락처와 동의 정보를 채운다.
        account.recordSignupDetails(phoneNumber, termsVersion, privacyVersion, agreedAt);
        return account;
    }
    /** 담당자 연락처·동의 정보를 가진 승인 대기 병원 계정을 생성한다. */
    public static UserAccount hospitalApplicant(String email, String passwordHash, String name, String phoneNumber,
            String termsVersion, String privacyVersion, Instant agreedAt) {
        // 1. 병원 역할만 부여하며 소속 병원은 승인할 때 연결한다.
        UserAccount account = create(email, passwordHash, name, Role.HOSPITAL_ADMIN);
        // 2. 담당자의 연락처와 실제 가입 동의를 기록한다.
        account.recordSignupDetails(phoneNumber, termsVersion, privacyVersion, agreedAt);
        return account;
    }
    /** 신규 가입에서 받은 연락처와 같은 서버 시각의 두 필수 동의를 기록한다. */
    private void recordSignupDetails(String phoneNumber, String termsVersion, String privacyVersion, Instant agreedAt) {
        // 1. 실제로 제출받은 연락처·동의 버전을 저장한다. 기존 계정의 빈 값은 보완하지 않는다.
        this.phoneNumber = Objects.requireNonNull(phoneNumber);
        this.termsVersion = Objects.requireNonNull(termsVersion);
        this.privacyVersion = Objects.requireNonNull(privacyVersion);
        // 2. 두 필수 동의는 서버에서 확인한 같은 시각을 사용한다.
        this.termsAgreedAt = Objects.requireNonNull(agreedAt);
        this.privacyAgreedAt = agreedAt;
    }
    /** 승인된 병원을 담당자 계정의 실제 소속으로 연결한다. */
    public void assignHospital(UUID hospitalId) {
        // 1. 승인 전 병원 담당자 계정인지 확인한다.
        if (role != Role.HOSPITAL_ADMIN || this.hospitalId != null) {
            throw new IllegalStateException("승인 전 병원 계정만 소속을 연결할 수 있습니다.");
        }
        // 2. 관리자가 승인하면서 만든 실제 병원을 연결한다.
        this.hospitalId = Objects.requireNonNull(hospitalId);
    }
    /** 환자의 이용 상태와 마지막 처리 기록을 함께 바꾸며 같은 상태 요청은 유지한다. */
    public void changePatientStatus(AccountStatus next, UUID administratorId, Instant changedAt) {
        // 1. 병원 담당자와 관리자 계정은 환자 이용 정지 대상으로 다루지 않는다.
        if (role != Role.PATIENT) throw new IllegalStateException("환자 계정만 이용 상태를 변경할 수 있습니다.");
        // 2. 재시도로 기록이 덮어써지지 않도록 상태가 같으면 유지한다.
        if (status == next) return;
        // 3. 서버에서 확인한 관리자·시각과 새 상태를 함께 기록한다.
        status = Objects.requireNonNull(next);
        statusChangedBy = Objects.requireNonNull(administratorId);
        statusChangedAt = Objects.requireNonNull(changedAt);
    }
    /** 공통 계정 정보와 서버가 결정한 역할로 새 계정을 만든다. */
    private static UserAccount create(String email, String passwordHash, String name, Role role) {
        // 1. 새 계정 객체와 식별자를 생성한다.
        UserAccount account = new UserAccount();
        account.id = UUID.randomUUID();
        // 2. 로그인 정보와 회원 이름, 역할을 설정한다.
        account.email = email;
        account.passwordHash = passwordHash;
        account.name = name;
        account.role = role;
        account.status = AccountStatus.ACTIVE;
        // 3. 생성한 계정을 반환한다. 실제 저장은 Repository에서 처리한다.
        return account;
    }
    /** 현재 서비스 이용 상태를 반환한다. */
    public AccountStatus getStatus() { return status; }
    /** 마지막 정지·해제를 처리한 관리자 ID를 반환한다. */
    public UUID getStatusChangedBy() { return statusChangedBy; }
    /** 마지막 상태 변경 시각을 반환하며 처리 전에는 null이다. */
    public Instant getStatusChangedAt() { return statusChangedAt; }
    /** 계정 ID를 반환한다. */
    public UUID getId() { return id; }
    /** 로그인 이메일을 반환한다. */
    public String getEmail() { return email; }
    /** 로그인 검증용 비밀번호 해시를 반환한다. API 응답에는 포함하지 않는다. */
    public String getPasswordHash() { return passwordHash; }
    /** 환자 또는 병원 담당자의 이름을 반환한다. */
    public String getName() { return name; }
    /** 계정의 회원 권한을 반환한다. */
    public Role getRole() { return role; }
    /** 소속 병원 ID를 반환하며 승인 전에는 NULL일 수 있다. */
    public UUID getHospitalId() { return hospitalId; }
    /** 환자 또는 담당자의 휴대전화 번호를 반환한다. */
    public String getPhoneNumber() { return phoneNumber; }
    /** 동의한 이용약관 버전을 반환한다. */
    public String getTermsVersion() { return termsVersion; }
    /** 이용약관에 동의한 시각을 반환한다. */
    public Instant getTermsAgreedAt() { return termsAgreedAt; }
    /** 동의한 개인정보 안내 버전을 반환한다. */
    public String getPrivacyVersion() { return privacyVersion; }
    /** 개인정보 수집·이용에 동의한 시각을 반환한다. */
    public Instant getPrivacyAgreedAt() { return privacyAgreedAt; }
    /** 계정 생성 시각을 반환한다. */
    public Instant getCreatedAt() { return createdAt; }
    /** 계정의 마지막 수정 시각을 반환한다. */
    public Instant getUpdatedAt() { return updatedAt; }
}
