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

    /** 소속 병원의 예약 하나를 잠금 없이 조회한다. 다른 병원 예약은 빈 값이다. */
    Optional<Reservation> findByIdAndHospitalId(UUID id, UUID hospitalId);

    /** 예약이 그 병원의 것인지 확인한다. */
    boolean existsByIdAndHospitalId(UUID id, UUID hospitalId);

    /** 잠금 순서를 정할 병원 ID만 읽는다. 잠금 전에 읽은 예약 엔티티의 낡은 버전을 재사용하지 않는다. */
    @Query("select r.hospitalId from Reservation r where r.id = :id and r.patientAccountId = :patientId")
    Optional<UUID> findHospitalIdOfPatient(@Param("id") UUID id, @Param("patientId") UUID patientId);

    /** 상태·일정 변경 전에 예약 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findForUpdate(@Param("id") UUID id);

    /** 소속 병원 조건으로 예약을 잠가 조회한다. 다른 병원의 예약은 반환하지 않는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id and r.hospitalId = :hospitalId")
    Optional<Reservation> findForHospitalUpdate(@Param("id") UUID id, @Param("hospitalId") UUID hospitalId);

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

    /** 여러 병원의 기간 안 취소되지 않은 예약 칸이다. 병원 탐색의 가장 빠른 예약 계산에 사용한다. */
    @Query("""
            select new com.barobom.backend.reservation.TakenSlot(r.hospitalId, r.reservationDate, r.startTime) from Reservation r
            where r.hospitalId in :hospitalIds and r.reservationDate between :from and :to
              and r.status <> com.barobom.backend.reservation.ReservationStatus.CANCELLED""")
    List<TakenSlot> findTakenSlots(@Param("hospitalIds") Collection<UUID> hospitalIds, @Param("from") LocalDate from,
            @Param("to") LocalDate to);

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

    /** 관리자 병원 목록 병원들의 그날 취소 제외 예약 수다. 예약이 없는 병원은 결과에 없다. [병원 ID, 건수] */
    @Query("""
            select r.hospitalId, count(r) from Reservation r
            where r.hospitalId in :hospitalIds and r.reservationDate = :date
              and r.status <> com.barobom.backend.reservation.ReservationStatus.CANCELLED
            group by r.hospitalId""")
    List<Object[]> countActiveByHospitalOn(@Param("hospitalIds") Collection<UUID> hospitalIds, @Param("date") LocalDate date);

    /** 관리자 회원 목록 환자들의 취소 제외 예약 수다. [환자 ID, 건수] */
    @Query("""
            select r.patientAccountId, count(r) from Reservation r
            where r.patientAccountId in :patientIds and r.status <> com.barobom.backend.reservation.ReservationStatus.CANCELLED
            group by r.patientAccountId""")
    List<Object[]> countActiveByPatient(@Param("patientIds") Collection<UUID> patientIds);

    /** 이 병원에 예약한 적 있는 환자 ID를 최근 예약일 순으로 조회한다. 이름 부분 검색은 escape '!'를 쓴다. */
    @Query(value = """
            select r.patientAccountId from Reservation r, com.barobom.backend.auth.UserAccount a
            where a.id = r.patientAccountId and r.hospitalId = :hospitalId and a.name like :pattern escape '!'
            group by r.patientAccountId order by max(r.reservationDate) desc, r.patientAccountId asc""",
            countQuery = """
            select count(distinct r.patientAccountId) from Reservation r, com.barobom.backend.auth.UserAccount a
            where a.id = r.patientAccountId and r.hospitalId = :hospitalId and a.name like :pattern escape '!'""")
    Page<UUID> findPatientIdsOfHospital(@Param("hospitalId") UUID hospitalId, @Param("pattern") String pattern, Pageable pageable);

    /** 목록 환자들의 이 병원 예약 일정·상태다. [환자 ID, 날짜, 시작 시각, 상태] */
    @Query("""
            select r.patientAccountId, r.reservationDate, r.startTime, r.status from Reservation r
            where r.hospitalId = :hospitalId and r.patientAccountId in :patientIds""")
    List<Object[]> findVisitsOfPatients(@Param("hospitalId") UUID hospitalId, @Param("patientIds") Collection<UUID> patientIds);

    /** 이 병원에 그 환자의 예약이 있는지 확인한다. */
    boolean existsByHospitalIdAndPatientAccountId(UUID hospitalId, UUID patientAccountId);

    /** 이 병원에서의 그 환자 예약을 최근 순으로 조회한다. 다른 병원 예약은 포함하지 않는다. */
    Page<Reservation> findByHospitalIdAndPatientAccountId(UUID hospitalId, UUID patientAccountId, Pageable pageable);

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
