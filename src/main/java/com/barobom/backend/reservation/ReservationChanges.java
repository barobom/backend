package com.barobom.backend.reservation;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * 환자와 병원이 같은 규칙으로 예약 일정을 변경·취소하는 공통 처리다.
 * 호출 전에 각 서비스가 권한·소속 확인과 병원 → 예약 순서의 잠금을 마쳐야 하며, 응답 변환도 각 서비스가 담당한다.
 */
@Component
public class ReservationChanges {
    private final ReservationRules rules;
    private final ReservationRepository reservations;
    private final ReservationSlots slots;

    /** 공통 검사 규칙·예약 저장소·기준 시각을 연결한다. */
    public ReservationChanges(ReservationRules rules, ReservationRepository reservations, ReservationSlots slots) {
        this.rules = rules; this.reservations = reservations; this.slots = slots;
    }

    /** 잠근 예약을 새 칸으로 옮기고 직전 일정과 처리 계정을 남긴다. 충돌하면 409이며 기존 일정은 롤백된다. */
    public void reschedule(Reservation reservation, ReservationDtos.Reschedule input, UUID actorAccountId) {
        // 1. 최신 버전·확정 상태·진료 전 여부를 검사하고 생성과 같은 규칙으로 새 칸을 확인한다. 자기 칸은 비어 있는 것으로 본다.
        rules.requireVersion(reservation, input.expectedVersion());
        rules.requireChangeable(reservation);
        LocalDateTime start = rules.seoulSlot(input.startsAt());
        rules.requireDifferentStart(reservation, start);
        rules.requireOpen(reservation.getHospitalId(), start, reservation.getId());
        // 2. 처리 계정과 시각은 서버에서 기록한다. 예약 ID·병원·환자·증상은 바꾸지 않는다.
        reservation.reschedule(start.toLocalDate(), start.toLocalTime(), start.toLocalTime().plusMinutes(SlotCalculator.SLOT_MINUTES),
                actorAccountId, now());
        // 3. 칸 검사 뒤 DB UNIQUE의 중복 칸 위반도 409로 안내한다. 다른 저장 실패는 그대로 롤백한다.
        try {
            reservations.saveAndFlush(reservation);
        } catch (DataIntegrityViolationException conflict) {
            if (conflict.getMostSpecificCause() instanceof java.sql.SQLException sql
                    && sql.getErrorCode() == 1062 && "23000".equals(sql.getSQLState())) throw rules.slotTaken();
            throw conflict;
        }
    }

    /** 잠근 예약을 취소하고 처리 계정·취소 주체·사유를 남긴다. 이미 취소된 예약은 버전과 관계없이 처음 기록을 유지한다. */
    public void cancel(Reservation reservation, ReservationDtos.Cancel input, UUID actorAccountId, ReservationActor actor) {
        if (reservation.getStatus() == ReservationStatus.CANCELLED) return;
        rules.requireVersion(reservation, input.expectedVersion());
        rules.requireChangeable(reservation);
        // 예약 행은 남겨 이력으로 보여 주고, 활성 칸에서 빠져 같은 칸을 다시 예약할 수 있다.
        reservation.cancel(actorAccountId, actor, input.reason(), now());
        reservations.saveAndFlush(reservation);
    }

    /** DB TIMESTAMP(6)에 맞춘 현재 UTC 시각이다. */
    private Instant now() { return slots.now().toInstant().truncatedTo(ChronoUnit.MICROS); }
}
