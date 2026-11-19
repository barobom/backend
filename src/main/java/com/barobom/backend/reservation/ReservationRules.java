package com.barobom.backend.reservation;

import com.barobom.backend.common.ApiException;
import com.barobom.backend.common.TimeConfig;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 환자와 병원이 같은 시간·상태·버전 규칙으로 예약을 생성·변경·취소하도록 검사한다. 권한 확인과 잠금은 각 서비스가 담당한다. */
@Component
public class ReservationRules {
    private final ReservationSlots slots;

    /** 병원 일정·휴무·예약 칸과 기준 시각을 확인하는 기능을 연결한다. */
    public ReservationRules(ReservationSlots slots) { this.slots = slots; }

    /** 요청 시각을 서울 기준으로 바꾸고 초·나노초가 있는 칸은 거절한다. */
    public LocalDateTime seoulSlot(OffsetDateTime startsAt) {
        LocalDateTime local = startsAt.atZoneSameInstant(TimeConfig.SEOUL).toLocalDateTime();
        if (local.getSecond() != 0 || local.getNano() != 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "RESERVATION_SLOT_UNAVAILABLE", "예약할 수 없는 시간입니다: OUTSIDE_HOURS");
        }
        return local;
    }

    /** 병원 행을 잠근 트랜잭션에서 시간·휴무·점심·중복을 검사한다. 변경 중인 자기 예약은 제외한다. */
    public void requireOpen(UUID hospitalId, LocalDateTime start, UUID excludeReservationId) {
        var reason = slots.check(hospitalId, start.toLocalDate(), start.toLocalTime(), excludeReservationId);
        if (reason == SlotCalculator.Reason.OPEN) return;
        if (reason == SlotCalculator.Reason.FULL) throw slotTaken();
        throw new ApiException(HttpStatus.BAD_REQUEST, "RESERVATION_SLOT_UNAVAILABLE", "예약할 수 없는 시간입니다: " + reason.name());
    }

    /** 확정 상태이고 아직 진료 시각이 오지 않은 예약만 변경·취소한다. */
    public void requireChangeable(Reservation reservation) {
        LocalDateTime start = reservation.getReservationDate().atTime(reservation.getStartTime());
        if (reservation.getStatus() != ReservationStatus.CONFIRMED || !start.isAfter(slots.now().toLocalDateTime())) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATUS_TRANSITION", "확정 상태이고 진료 시각 전인 예약만 변경·취소할 수 있습니다.");
        }
    }

    /** 화면에서 읽은 버전이 바뀌었으면 덮어쓰지 않고 다시 조회하도록 안내한다. */
    public void requireVersion(Reservation reservation, long expectedVersion) {
        if (reservation.apiVersion() != expectedVersion) {
            throw new ApiException(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION", "예약이 다른 곳에서 변경되었습니다. 다시 조회해 주세요.");
        }
    }

    /** 현재 예약과 같은 날짜·시각으로 바꾸는 요청을 거절한다. */
    public void requireDifferentStart(Reservation reservation, LocalDateTime start) {
        if (start.toLocalDate().equals(reservation.getReservationDate()) && start.toLocalTime().equals(reservation.getStartTime())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "현재 예약과 같은 시간입니다.");
        }
    }

    /** 칸 검사나 DB 중복 제약에 걸렸을 때 같은 공개 오류로 안내한다. */
    ApiException slotTaken() {
        return new ApiException(HttpStatus.CONFLICT, "SLOT_NOT_AVAILABLE", "이미 예약된 시간입니다. 다른 시간을 선택해 주세요.");
    }
}
