package com.barobom.backend.auth;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.util.UUID;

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

    protected UserAccount() { }
    public static UserAccount patient(String email, String passwordHash, String name) {
        UserAccount account = new UserAccount();
        account.id = UUID.randomUUID();
        account.email = email;
        account.passwordHash = passwordHash;
        account.name = name;
        account.role = Role.PATIENT;
        return account;
    }
    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getName() { return name; }
    public Role getRole() { return role; }
    public UUID getHospitalId() { return hospitalId; }
}
