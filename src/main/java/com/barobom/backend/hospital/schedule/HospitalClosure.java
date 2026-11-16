package com.barobom.backend.hospital.schedule;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 병원 담당자가 지정한 하루 단위 임시 휴무다. 병원·작성자는 UUID 값만 보관하고 FK는 SQL에만 둔다. */
@Entity
@Table(name = "hospital_closures", schema = "barobom")
public class HospitalClosure {
    @Id @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 36) private UUID id;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "hospital_id", nullable = false, length = 36, updatable = false) private UUID hospitalId;
    // Asia/Seoul 진료 날짜이므로 시간대 변환 없이 DATE로 저장한다.
    @Column(name = "closure_date", nullable = false, updatable = false) private LocalDate closureDate;
    @Column(length = 100, updatable = false) private String reason;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "created_by", nullable = false, length = 36, updatable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;

    /** JPA가 저장된 임시 휴무를 복원할 때 사용하는 기본 생성자다. */
    protected HospitalClosure() { }

    /** 병원·날짜·선택 사유와 서버가 정한 작성자·시각으로 임시 휴무를 만든다. */
    public static HospitalClosure of(UUID hospitalId, LocalDate closureDate, String reason, UUID createdBy, Instant createdAt) {
        HospitalClosure closure = new HospitalClosure();
        closure.id = UUID.randomUUID();
        closure.hospitalId = Objects.requireNonNull(hospitalId);
        closure.closureDate = Objects.requireNonNull(closureDate);
        closure.reason = reason;
        closure.createdBy = Objects.requireNonNull(createdBy);
        closure.createdAt = Objects.requireNonNull(createdAt);
        return closure;
    }

    /** 임시 휴무 ID를 반환한다. */
    public UUID getId() { return id; }
    /** 휴무를 지정한 병원 ID를 반환한다. */
    public UUID getHospitalId() { return hospitalId; }
    /** Asia/Seoul 기준 휴무 날짜를 반환한다. */
    public LocalDate getClosureDate() { return closureDate; }
    /** 화면에 표시할 휴무 사유를 반환하며 없으면 null이다. */
    public String getReason() { return reason; }
    /** 휴무를 지정한 병원 담당자 계정 ID를 반환한다. */
    public UUID getCreatedBy() { return createdBy; }
    /** 휴무를 지정한 UTC 시각을 반환한다. */
    public Instant getCreatedAt() { return createdAt; }
}
