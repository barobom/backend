-- 1. 기존 승인 병원은 이용 가능 상태를 유지하고 마지막 정지·해제 정보만 추가한다.
ALTER TABLE barobom.hospitals
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN status_changed_by CHAR(36),
    ADD COLUMN status_changed_at TIMESTAMP(6) NULL,
    ADD CONSTRAINT chk_hospitals_status CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    ADD CONSTRAINT fk_hospitals_status_admin FOREIGN KEY (status_changed_by) REFERENCES barobom.user_accounts(id),
    -- 처리자와 시각은 함께 기록하며 정지 상태에는 반드시 처리 기록이 있어야 한다.
    ADD CONSTRAINT chk_hospitals_status_change CHECK (
        (status = 'ACTIVE' AND status_changed_by IS NULL AND status_changed_at IS NULL)
        OR (status_changed_by IS NOT NULL AND status_changed_at IS NOT NULL)),
    ADD INDEX idx_hospitals_name_id (name, id);
