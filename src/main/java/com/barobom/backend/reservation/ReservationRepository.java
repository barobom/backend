package com.barobom.backend.reservation;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 예약 저장과 본인·병원 조건이 걸린 조회를 제공한다. 다른 환자의 예약은 ID만으로 찾지 않는다. */
public interface ReservationRepository extends JpaRepository<Reservation, UUID> {
    /** 본인 예약만 조회한다. 다른 환자의 예약은 없는 것과 같게 취급한다. */
    Optional<Reservation> findByIdAndPatientAccountId(UUID id, UUID patientAccountId);

    /** 상태·일정 변경 전에 예약 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findForUpdate(@Param("id") UUID id);

    /** 같은 환자의 같은 Idempotency-Key 예약을 찾는다. */
    Optional<Reservation> findByPatientAccountIdAndIdempotencyKey(UUID patientAccountId, String idempotencyKey);

    /** 그날 취소되지 않은 예약의 시작 시각이다. 일정 변경 화면은 자기 예약을 제외한다. */
    @Query("""
            select r.startTime from Reservation r
            where r.hospitalId = :hospitalId and r.reservationDate = :date
              and r.status <> com.barobom.backend.reservation.ReservationStatus.CANCELLED
              and (:excludeId is null or r.id <> :excludeId)""")
    List<LocalTime> findTakenStartTimes(@Param("hospitalId") UUID hospitalId, @Param("date") LocalDate date,
            @Param("excludeId") UUID excludeId);

    /** 지정한 날짜 이후의 확정 예약이다. 운영 일정 변경·임시 휴무 충돌 검사에 사용한다. */
    List<Reservation> findByHospitalIdAndStatusAndReservationDateGreaterThanEqual(UUID hospitalId, ReservationStatus status, LocalDate from);

    /** 그날의 확정 예약이다. 임시 휴무 충돌 검사에 사용한다. */
    List<Reservation> findByHospitalIdAndStatusAndReservationDate(UUID hospitalId, ReservationStatus status, LocalDate date);

    /** 병원의 하루 예약을 시간순으로 조회한다. 취소된 예약도 포함한다. */
    List<Reservation> findByHospitalIdAndReservationDateOrderByStartTimeAscCreatedAtAsc(UUID hospitalId, LocalDate date);

    /** 목록 환자들의 이 병원 진료 완료 일정이다. 초진 판정에 사용한다. [환자 ID, 날짜, 시작 시각] */
    @Query("""
            select r.patientAccountId, r.reservationDate, r.startTime from Reservation r
            where r.hospitalId = :hospitalId and r.patientAccountId in :patientIds
              and r.status = com.barobom.backend.reservation.ReservationStatus.COMPLETED""")
    List<Object[]> findCompletedVisits(@Param("hospitalId") UUID hospitalId, @Param("patientIds") Collection<UUID> patientIds);

    /** 기간의 날짜별 활성 예약 수와 취소 수다. [날짜, 활성 수, 취소 수] */
    @Query("""
            select r.reservationDate,
                   sum(case when r.status <> com.barobom.backend.reservation.ReservationStatus.CANCELLED then 1 else 0 end),
                   sum(case when r.status = com.barobom.backend.reservation.ReservationStatus.CANCELLED then 1 else 0 end)
            from Reservation r where r.hospitalId = :hospitalId and r.reservationDate between :from and :to
            group by r.reservationDate""")
    List<Object[]> countByDate(@Param("hospitalId") UUID hospitalId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 아직 끝나지 않은 확정·내원 예약을 가까운 순서로 조회한다. */
    @Query("""
            select r from Reservation r
            where r.patientAccountId = :patientId and r.status in :active
              and (r.reservationDate > :today or (r.reservationDate = :today and r.endTime > :now))
            order by r.reservationDate asc, r.startTime asc, r.id asc""")
    Page<Reservation> findUpcoming(@Param("patientId") UUID patientId, @Param("active") Collection<ReservationStatus> active,
            @Param("today") LocalDate today, @Param("now") LocalTime now, Pageable pageable);

    /** 끝났거나 취소·완료·미내원 처리된 예약을 최근 순서로 조회한다. */
    @Query("""
            select r from Reservation r
            where r.patientAccountId = :patientId
              and (r.status not in :active or r.reservationDate < :today or (r.reservationDate = :today and r.endTime <= :now))
            order by r.reservationDate desc, r.startTime desc, r.id desc""")
    Page<Reservation> findPast(@Param("patientId") UUID patientId, @Param("active") Collection<ReservationStatus> active,
            @Param("today") LocalDate today, @Param("now") LocalTime now, Pageable pageable);
}
