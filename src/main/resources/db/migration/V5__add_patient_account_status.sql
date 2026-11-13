-- 1. 기존 계정은 모두 ACTIVE로 유지하고 환자의 마지막 정지·해제 기록을 추가한다.
ALTER TABLE barobom.user_accounts
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN status_changed_by CHAR(36),
    ADD COLUMN status_changed_at TIMESTAMP(6) NULL,
    ADD CONSTRAINT chk_accounts_status CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    ADD CONSTRAINT fk_accounts_status_admin FOREIGN KEY (status_changed_by) REFERENCES barobom.user_accounts(id),
    -- 처리자·시각은 함께 저장하며 정지 상태에는 처리 기록이 필요하다.
    ADD CONSTRAINT chk_accounts_status_change CHECK (
        (status = 'ACTIVE' AND status_changed_by IS NULL AND status_changed_at IS NULL)
        OR (status_changed_by IS NOT NULL AND status_changed_at IS NOT NULL)),
    -- 이번 회원 관리 기능은 환자만 대상으로 한다. 병원 이용 정지는 hospitals에서 관리한다.
    ADD CONSTRAINT chk_accounts_patient_status CHECK (
        role = 'PATIENT' OR (status = 'ACTIVE' AND status_changed_by IS NULL AND status_changed_at IS NULL)),
    ADD INDEX idx_accounts_role_created_id (role, created_at, id);
