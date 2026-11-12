package com.barobom.backend.hospital;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/** 가입 신청 승인 후 생성되는 실제 병원이며 신청서와 독립적으로 운영 정보를 보관한다. */
@Entity
@Table(name = "hospitals", schema = "barobom")
public class Hospital {
    @Id @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 36) private UUID id;
    @Embedded private HospitalInformation information;
    @CreationTimestamp @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @UpdateTimestamp @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected Hospital() { }
    public static Hospital register(HospitalInformation information) {
        Hospital hospital = new Hospital();
        hospital.id = UUID.randomUUID();
        hospital.information = information;
        return hospital;
    }
    public UUID getId() { return id; }
    public HospitalInformation getInformation() { return information; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
