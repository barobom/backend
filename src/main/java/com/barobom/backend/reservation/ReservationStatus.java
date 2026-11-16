package com.barobom.backend.reservation;

/** 예약 상태다. 값 목록은 reservations.status의 CHECK 제약과 같다. */
public enum ReservationStatus {
    /** 예약이 확정되어 내원을 기다린다. */
    CONFIRMED,
    /** 환자가 내원했다. */
    CHECKED_IN,
    /** 진료가 끝났다. */
    COMPLETED,
    /** 환자가 예약을 취소했다. 행은 삭제하지 않는다. */
    CANCELLED,
    /** 진료 시각이 지나도록 내원하지 않았다. */
    NO_SHOW
}
