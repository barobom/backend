package com.barobom.backend.reservation;

/**
 * 예약을 변경·취소한 주체의 구분이다. 계정 ID와 별도로 저장해 화면에 "환자 취소"·"병원 취소"를 표시한다.
 * 처리한 실제 계정은 status_changed_by·rescheduled_by에 남는다.
 */
public enum ReservationActor {
    /** 예약한 환자 본인이다. */
    PATIENT,
    /** 소속 병원 담당자다. */
    HOSPITAL
}
