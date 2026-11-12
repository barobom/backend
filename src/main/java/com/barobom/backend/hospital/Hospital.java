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

    /** JPA가 저장된 병원을 복원할 때 사용하는 기본 생성자다. */
    protected Hospital() { }
    /** 승인된 가입 신청의 정보로 병원 객체를 생성한다. */
    public static Hospital register(HospitalInformation information) {
        // 1. 병원 객체와 식별자를 생성한다.
        Hospital hospital = new Hospital();
        hospital.id = UUID.randomUUID();
        // 2. 승인된 병원 정보를 연결한다. 저장과 승인 처리는 서비스에서 담당한다.
        hospital.information = information;
        return hospital;
    }
    /** 병원 ID를 반환한다. */
    public UUID getId() { return id; }
    /** 병원 기본 정보와 주소를 반환한다. */
    public HospitalInformation getInformation() { return information; }
    /** 병원 정보가 생성된 시각을 반환한다. */
    public Instant getCreatedAt() { return createdAt; }
    /** 병원 정보의 마지막 수정 시각을 반환한다. */
    public Instant getUpdatedAt() { return updatedAt; }
}
