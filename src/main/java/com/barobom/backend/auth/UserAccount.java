package com.barobom.backend.auth;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.util.UUID;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/** Private persistence model; credentials are never returned as an API object. */
@Entity
@Table(name = "user_accounts", schema = "barobom")
public class UserAccount {
    @Id @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 36) private UUID id;
    @Column(nullable = false, unique = true, length = 254) private String email;
    @Column(name = "password_hash", nullable = false, length = 100) private String passwordHash;
    @Column(nullable = false, length = 50) private String name;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) private Role role;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "hospital_id", length = 36) private UUID hospitalId;
    @Column(name = "phone_number", length = 20) private String phoneNumber;
    @Column(name = "terms_version", length = 30) private String termsVersion;
    @Column(name = "terms_agreed_at") private Instant termsAgreedAt;
    @Column(name = "privacy_version", length = 30) private String privacyVersion;
    @Column(name = "privacy_agreed_at") private Instant privacyAgreedAt;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected UserAccount() { }
    public static UserAccount patient(String email, String passwordHash, String name) {
        return create(email, passwordHash, name, Role.PATIENT);
    }
    /** Creates an unapproved account; hospital access must also require approval and a hospital ID. */
    public static UserAccount hospitalApplicant(String email, String passwordHash, String name) {
        return create(email, passwordHash, name, Role.HOSPITAL_ADMIN);
    }
    private static UserAccount create(String email, String passwordHash, String name, Role role) {
        UserAccount account = new UserAccount();
        account.id = UUID.randomUUID();
        account.email = email;
        account.passwordHash = passwordHash;
        account.name = name;
        account.role = role;
        return account;
    }
    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getName() { return name; }
    public Role getRole() { return role; }
    public UUID getHospitalId() { return hospitalId; }
    public String getPhoneNumber() { return phoneNumber; }
    public String getTermsVersion() { return termsVersion; }
    public Instant getTermsAgreedAt() { return termsAgreedAt; }
    public String getPrivacyVersion() { return privacyVersion; }
    public Instant getPrivacyAgreedAt() { return privacyAgreedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
