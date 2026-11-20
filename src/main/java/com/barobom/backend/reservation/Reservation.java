package com.barobom.backend.reservation;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 환자 한 명의 병원 예약 한 칸이다. 병원·환자·처리자는 UUID 값만 보관하고 FK는 SQL에만 둔다. 상태 변경은 도메인 메서드로만 한다. */
@Entity
@Table(name = "reservations", schema = "barobom")
public class Reservation {
    @Id @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 36) private UUID id;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "hospital_id", nullable = false, length = 36, updatable = false) private UUID hospitalId;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "patient_account_id", nullable = false, length = 36, updatable = false) private UUID patientAccountId;
    // 진료 날짜·시각은 병원 벽시계 값이다. 시각은 JVM 시간대와 무관하게 JDBC 4.2로 직접 저장한다.
    @Column(name = "reservation_date", nullable = false) private LocalDate reservationDate;
    @JdbcTypeCode(SqlTypes.LOCAL_TIME) @Column(name = "start_time", nullable = false) private LocalTime startTime;
    @JdbcTypeCode(SqlTypes.LOCAL_TIME) @Column(name = "end_time", nullable = false) private LocalTime endTime;
    @Column(length = 500, updatable = false) private String symptom;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private ReservationStatus status;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "status_changed_by", length = 36) private UUID statusChangedBy;
    @Column(name = "status_changed_at") private Instant statusChangedAt;
    @Column(name = "previous_date") private LocalDate previousDate;
    @JdbcTypeCode(SqlTypes.LOCAL_TIME) @Column(name = "previous_start_time") private LocalTime previousStartTime;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "rescheduled_by", length = 36) private UUID rescheduledBy;
    @Column(name = "rescheduled_at") private Instant rescheduledAt;
    @Column(name = "cancel_reason", length = 200) private String cancelReason;
    @Enumerated(EnumType.STRING) @Column(name = "cancelled_by_role", length = 20) private ReservationActor cancelledBy;
    // 진료 메모는 병원 담당자 기능에서만 읽고 쓴다.
    @Column(columnDefinition = "TEXT") private String memo;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "memo_written_by", length = 36) private UUID memoWrittenBy;
    @Column(name = "memo_written_at") private Instant memoWrittenAt;
    @Column(name = "idempotency_key", length = 64, updatable = false) private String idempotencyKey;
    @Column(name = "idempotency_fingerprint", length = 64, updatable = false, columnDefinition = "CHAR(64)") private String idempotencyFingerprint;
    // DB 버전은 0부터 시작한다. API에는 1부터 보이도록 apiVersion()을 사용한다.
    @Version @Column(nullable = false) private Long version;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    /** JPA가 저장된 예약을 복원할 때 사용하는 기본 생성자다. */
    protected Reservation() { }

    /** 확정 상태의 새 예약을 만든다. 칸 검사와 저장은 서비스가 같은 트랜잭션에서 담당한다. */
    public static Reservation confirm(UUID hospitalId, UUID patientAccountId, LocalDate date, LocalTime start, LocalTime end,
            String symptom, String idempotencyKey, String idempotencyFingerprint, Instant now) {
        Reservation reservation = new Reservation();
        reservation.id = UUID.randomUUID();
        reservation.hospitalId = Objects.requireNonNull(hospitalId);
        reservation.patientAccountId = Objects.requireNonNull(patientAccountId);
        reservation.reservationDate = Objects.requireNonNull(date);
        reservation.startTime = Objects.requireNonNull(start);
        reservation.endTime = Objects.requireNonNull(end);
        reservation.symptom = symptom;
        reservation.status = ReservationStatus.CONFIRMED;
        reservation.idempotencyKey = idempotencyKey;
        reservation.idempotencyFingerprint = idempotencyFingerprint;
        reservation.createdAt = Objects.requireNonNull(now);
        reservation.updatedAt = now;
        return reservation;
    }

    /** 직전 일정을 남기고 새 칸으로 옮긴다. 상태 검사와 칸 검사는 서비스가 먼저 수행한다. */
    public void reschedule(LocalDate date, LocalTime start, LocalTime end, UUID changedBy, Instant now) {
        previousDate = reservationDate;
        previousStartTime = startTime;
        reservationDate = Objects.requireNonNull(date);
        startTime = Objects.requireNonNull(start);
        endTime = Objects.requireNonNull(end);
        rescheduledBy = Objects.requireNonNull(changedBy);
        rescheduledAt = Objects.requireNonNull(now);
        updatedAt = now;
    }

    /** 예약을 취소하고 취소 주체(환자·병원)를 남긴다. 이미 취소된 예약은 기존 기록을 유지하고 false를 반환한다. */
    public boolean cancel(UUID changedBy, ReservationActor actor, String reason, Instant now) {
        if (status == ReservationStatus.CANCELLED) return false;
        status = ReservationStatus.CANCELLED;
        statusChangedBy = Objects.requireNonNull(changedBy);
        statusChangedAt = Objects.requireNonNull(now);
        cancelledBy = Objects.requireNonNull(actor);
        cancelReason = reason;
        updatedAt = now;
        return true;
    }

    /** 병원 담당자의 내원·진료 완료·미내원 처리다. 전이 규칙은 서비스가 먼저 검사한다. 진료 완료는 메모를 함께 기록한다. */
    public void changeStatus(ReservationStatus next, UUID changedBy, String completionMemo, Instant now) {
        status = Objects.requireNonNull(next);
        statusChangedBy = Objects.requireNonNull(changedBy);
        statusChangedAt = Objects.requireNonNull(now);
        if (next == ReservationStatus.COMPLETED) {
            memo = Objects.requireNonNull(completionMemo);
            memoWrittenBy = changedBy;
            memoWrittenAt = now;
        }
        updatedAt = now;
    }

    /** 진료 메모를 반환한다. 병원 담당자 응답에서만 사용한다. */
    public String getMemo() { return memo; }

    /** API에 노출하는 1부터 시작하는 버전이다. expectedVersion과 비교한다. */
    public long apiVersion() { return version == null ? 1 : version + 1; }

    /** 예약 ID를 반환한다. */
    public UUID getId() { return id; }
    /** 예약한 병원 ID를 반환한다. */
    public UUID getHospitalId() { return hospitalId; }
    /** 예약한 환자 계정 ID를 반환한다. */
    public UUID getPatientAccountId() { return patientAccountId; }
    /** Asia/Seoul 진료 날짜를 반환한다. */
    public LocalDate getReservationDate() { return reservationDate; }
    /** 칸 시작 시각을 반환한다. */
    public LocalTime getStartTime() { return startTime; }
    /** 칸 종료 시각을 반환한다. */
    public LocalTime getEndTime() { return endTime; }
    /** 환자가 입력한 증상을 반환하며 없으면 null이다. */
    public String getSymptom() { return symptom; }
    /** 현재 상태를 반환한다. */
    public ReservationStatus getStatus() { return status; }
    /** 마지막 상태 변경 계정을 반환한다. */
    public UUID getStatusChangedBy() { return statusChangedBy; }
    /** 마지막 상태 변경 UTC 시각을 반환한다. */
    public Instant getStatusChangedAt() { return statusChangedAt; }
    /** 직전 일정 날짜를 반환하며 변경한 적이 없으면 null이다. */
    public LocalDate getPreviousDate() { return previousDate; }
    /** 직전 일정 시작 시각을 반환하며 변경한 적이 없으면 null이다. */
    public LocalTime getPreviousStartTime() { return previousStartTime; }
    /** 취소 사유를 반환하며 없으면 null이다. */
    public String getCancelReason() { return cancelReason; }
    /** 취소 주체를 반환하며 취소되지 않았으면 null이다. */
    public ReservationActor getCancelledBy() { return cancelledBy; }
    /** 진료 메모 작성 UTC 시각을 반환하며 메모가 없으면 null이다. 병원 담당자 응답에서만 사용한다. */
    public Instant getMemoWrittenAt() { return memoWrittenAt; }
    /** 같은 요청 판별용 키를 반환한다. */
    public String getIdempotencyKey() { return idempotencyKey; }
    /** 같은 키의 요청 본문을 비교하는 해시를 반환한다. */
    public String getIdempotencyFingerprint() { return idempotencyFingerprint; }
    /** 예약 생성 UTC 시각을 반환한다. */
    public Instant getCreatedAt() { return createdAt; }
}
