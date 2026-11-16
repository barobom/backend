-- 환자 예약을 저장한다. 날짜·시각은 Asia/Seoul 벽시계 값이며 기록 시각은 UTC TIMESTAMP(6)다.
CREATE TABLE barobom.reservations (
    id CHAR(36) NOT NULL,
    hospital_id CHAR(36) NOT NULL,
    patient_account_id CHAR(36) NOT NULL,
    reservation_date DATE NOT NULL,
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    symptom VARCHAR(500),
    status VARCHAR(20) NOT NULL,
    status_changed_by CHAR(36),
    status_changed_at TIMESTAMP(6) NULL,
    -- 직전 일정은 "10:00 → 10:30 변경" 표시에 사용한다.
    previous_date DATE,
    previous_start_time TIME,
    rescheduled_by CHAR(36),
    rescheduled_at TIMESTAMP(6) NULL,
    cancel_reason VARCHAR(200),
    -- 진료 메모는 병원 담당자만 조회한다. 환자 응답에는 넣지 않는다.
    memo TEXT,
    memo_written_by CHAR(36),
    memo_written_at TIMESTAMP(6) NULL,
    idempotency_key VARCHAR(64),
    -- 같은 키의 재요청이 같은 본문인지 비교하는 SHA-256 값이다.
    idempotency_fingerprint CHAR(64),
    version BIGINT NOT NULL DEFAULT 0,
    -- 취소되지 않은 예약만 병원 ID를 가져 아래 UNIQUE로 같은 칸의 활성 예약을 1건으로 제한한다.
    active_slot CHAR(36) GENERATED ALWAYS AS (CASE WHEN status <> 'CANCELLED' THEN hospital_id END) STORED,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_reservations_hospital FOREIGN KEY (hospital_id) REFERENCES barobom.hospitals(id),
    CONSTRAINT fk_reservations_patient FOREIGN KEY (patient_account_id) REFERENCES barobom.user_accounts(id),
    CONSTRAINT fk_reservations_status_changer FOREIGN KEY (status_changed_by) REFERENCES barobom.user_accounts(id),
    CONSTRAINT fk_reservations_rescheduler FOREIGN KEY (rescheduled_by) REFERENCES barobom.user_accounts(id),
    CONSTRAINT fk_reservations_memo_writer FOREIGN KEY (memo_written_by) REFERENCES barobom.user_accounts(id),
    CONSTRAINT uk_reservations_active_slot UNIQUE (active_slot, reservation_date, start_time),
    CONSTRAINT uk_reservations_idempotency UNIQUE (patient_account_id, idempotency_key),
    CONSTRAINT chk_reservations_status CHECK (status IN ('CONFIRMED', 'CHECKED_IN', 'COMPLETED', 'CANCELLED', 'NO_SHOW')),
    CONSTRAINT chk_reservations_time CHECK (start_time < end_time),
    -- 처리자와 시각은 함께 기록하며 확정 외 상태에는 반드시 처리 기록이 있어야 한다.
    CONSTRAINT chk_reservations_status_change CHECK (
        (status_changed_by IS NULL AND status_changed_at IS NULL AND status = 'CONFIRMED')
        OR (status_changed_by IS NOT NULL AND status_changed_at IS NOT NULL)),
    CONSTRAINT chk_reservations_previous CHECK ((previous_date IS NULL) = (previous_start_time IS NULL)),
    CONSTRAINT chk_reservations_reschedule CHECK ((rescheduled_by IS NULL) = (rescheduled_at IS NULL)
        AND (rescheduled_by IS NULL) = (previous_date IS NULL)),
    CONSTRAINT chk_reservations_memo CHECK ((memo_written_by IS NULL) = (memo_written_at IS NULL)
        AND (memo IS NULL) = (memo_written_by IS NULL)),
    CONSTRAINT chk_reservations_idempotency CHECK ((idempotency_key IS NULL) = (idempotency_fingerprint IS NULL)),
    INDEX idx_reservations_hospital_day (hospital_id, reservation_date, start_time),
    INDEX idx_reservations_patient_day (patient_account_id, reservation_date)
);
