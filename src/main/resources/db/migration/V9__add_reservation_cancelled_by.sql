-- 예약을 누가 취소했는지(환자·병원) 저장한다. 환자 화면의 "병원에서 취소한 예약", 병원 이력의 "환자 취소/병원 취소" 표시에 사용한다.
ALTER TABLE barobom.reservations
    ADD COLUMN cancelled_by_role VARCHAR(20) NULL AFTER cancel_reason;

-- 이미 취소된 예약은 취소 처리자로 채운다. 취소 API는 예약한 환자 본인과 소속 병원 담당자만 호출할 수 있으므로
-- 처리자가 예약 환자 본인이면 PATIENT, 그 외에는 HOSPITAL이다. 취소 행은 처리자가 항상 있다(chk_reservations_status_change).
UPDATE barobom.reservations
SET cancelled_by_role = CASE WHEN status_changed_by = patient_account_id THEN 'PATIENT' ELSE 'HOSPITAL' END
WHERE status = 'CANCELLED';

ALTER TABLE barobom.reservations
    ADD CONSTRAINT chk_reservations_cancelled_by CHECK (cancelled_by_role IN ('PATIENT', 'HOSPITAL')),
    -- 취소된 예약만 취소 주체를 가진다.
    ADD CONSTRAINT chk_reservations_cancelled_by_status CHECK ((status = 'CANCELLED') = (cancelled_by_role IS NOT NULL));
