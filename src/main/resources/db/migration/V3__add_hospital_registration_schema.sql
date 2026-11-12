-- 1. 승인된 병원을 저장할 테이블을 만든다. 주소의 좌표 변환은 프론트에서 처리한다.
CREATE TABLE barobom.hospitals (
    id CHAR(36) PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    department_code VARCHAR(30) NOT NULL,
    business_registration_number CHAR(10) NOT NULL,
    address VARCHAR(255) NOT NULL,
    address_detail VARCHAR(100),
    phone_number VARCHAR(20) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_hospitals_business_number UNIQUE (business_registration_number)
);

-- 2. 계정 정보를 확장하고 승인 전 병원 계정의 hospital_id=NULL을 허용한다.
-- V2에서 자동 생성된 세 번째 CHECK만 교체하고 기존 역할·이메일 제약은 유지한다.
ALTER TABLE barobom.user_accounts
    DROP CHECK user_accounts_chk_3,
    -- 기존 계정에 없는 전화번호·동의 정보는 임의로 채우지 않고 NULL을 허용한다.
    ADD COLUMN phone_number VARCHAR(20),
    ADD COLUMN terms_version VARCHAR(30),
    ADD COLUMN terms_agreed_at TIMESTAMP(6) NULL,
    ADD COLUMN privacy_version VARCHAR(30),
    ADD COLUMN privacy_agreed_at TIMESTAMP(6) NULL,
    ADD COLUMN updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    ADD CONSTRAINT chk_accounts_hospital_role CHECK (role = 'HOSPITAL_ADMIN' OR hospital_id IS NULL),
    -- 동의 버전과 시각은 둘 다 있거나 둘 다 없어야 한다.
    ADD CONSTRAINT chk_accounts_terms_pair CHECK (
        (terms_version IS NULL AND terms_agreed_at IS NULL)
        OR (terms_version IS NOT NULL AND terms_agreed_at IS NOT NULL)),
    ADD CONSTRAINT chk_accounts_privacy_pair CHECK (
        (privacy_version IS NULL AND privacy_agreed_at IS NULL)
        OR (privacy_version IS NOT NULL AND privacy_agreed_at IS NOT NULL)),
    ADD CONSTRAINT fk_accounts_hospital FOREIGN KEY (hospital_id) REFERENCES barobom.hospitals(id);

-- 3. 신청 당시 병원 정보와 심사 결과를 실제 병원 정보와 분리해 저장한다.
CREATE TABLE barobom.hospital_signup_applications (
    id CHAR(36) PRIMARY KEY,
    applicant_account_id CHAR(36) NOT NULL,
    hospital_name VARCHAR(100) NOT NULL,
    department_code VARCHAR(30) NOT NULL,
    business_registration_number CHAR(10) NOT NULL,
    address VARCHAR(255) NOT NULL,
    address_detail VARCHAR(100),
    hospital_phone_number VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    rejection_reason VARCHAR(500),
    reviewed_by CHAR(36),
    reviewed_at TIMESTAMP(6) NULL,
    approved_hospital_id CHAR(36),
    hospital_info_agreement_version VARCHAR(30) NOT NULL,
    hospital_info_agreed_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_applications_applicant UNIQUE (applicant_account_id),
    CONSTRAINT uq_applications_approved_hospital UNIQUE (approved_hospital_id),
    CONSTRAINT fk_applications_applicant FOREIGN KEY (applicant_account_id) REFERENCES barobom.user_accounts(id),
    CONSTRAINT fk_applications_reviewer FOREIGN KEY (reviewed_by) REFERENCES barobom.user_accounts(id),
    CONSTRAINT fk_applications_hospital FOREIGN KEY (approved_hospital_id) REFERENCES barobom.hospitals(id),
    CONSTRAINT chk_applications_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    -- 대기는 결과 없음, 승인은 검토자·시각·병원, 반려는 검토자·시각·사유가 필요하다.
    CONSTRAINT chk_applications_review_state CHECK (
        (status = 'PENDING' AND reviewed_by IS NULL AND reviewed_at IS NULL
            AND rejection_reason IS NULL AND approved_hospital_id IS NULL)
        OR (status = 'APPROVED' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL
            AND rejection_reason IS NULL AND approved_hospital_id IS NOT NULL)
        OR (status = 'REJECTED' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL
            AND rejection_reason IS NOT NULL AND CHAR_LENGTH(TRIM(rejection_reason)) > 0
            AND approved_hospital_id IS NULL)),
    INDEX idx_applications_status_created (status, created_at)
);

-- 4. 신청 일정과 실제 운영 일정을 분리하고 부모 ID·요일 조합으로 중복을 막는다.
CREATE TABLE barobom.hospital_application_hours (
    application_id CHAR(36) NOT NULL,
    day_of_week TINYINT NOT NULL,
    closed BOOLEAN NOT NULL,
    open_time TIME,
    close_time TIME,
    break_start TIME,
    break_end TIME,
    PRIMARY KEY (application_id, day_of_week),
    CONSTRAINT fk_application_hours_application FOREIGN KEY (application_id)
        REFERENCES barobom.hospital_signup_applications(id),
    CONSTRAINT chk_application_hours_day CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT chk_application_hours_closed CHECK (closed IN (0, 1)),
    -- 휴무일에는 시간이 없어야 하며 점심시간은 진료 시간 안에 있어야 한다.
    CONSTRAINT chk_application_hours_times CHECK (
        (closed = 1 AND open_time IS NULL AND close_time IS NULL AND break_start IS NULL AND break_end IS NULL)
        OR (closed = 0 AND open_time IS NOT NULL AND close_time IS NOT NULL
            AND open_time >= '00:00:00' AND close_time < '24:00:00' AND open_time < close_time
            AND ((break_start IS NULL AND break_end IS NULL)
                OR (break_start IS NOT NULL AND break_end IS NOT NULL
                    AND open_time <= break_start AND break_start < break_end AND break_end <= close_time))))
);

CREATE TABLE barobom.hospital_operating_hours (
    hospital_id CHAR(36) NOT NULL,
    day_of_week TINYINT NOT NULL,
    closed BOOLEAN NOT NULL,
    open_time TIME,
    close_time TIME,
    break_start TIME,
    break_end TIME,
    PRIMARY KEY (hospital_id, day_of_week),
    CONSTRAINT fk_operating_hours_hospital FOREIGN KEY (hospital_id) REFERENCES barobom.hospitals(id),
    CONSTRAINT chk_operating_hours_day CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT chk_operating_hours_closed CHECK (closed IN (0, 1)),
    -- 실제 운영 일정에도 신청 일정과 같은 진료·휴무·점심시간 제약을 적용한다.
    CONSTRAINT chk_operating_hours_times CHECK (
        (closed = 1 AND open_time IS NULL AND close_time IS NULL AND break_start IS NULL AND break_end IS NULL)
        OR (closed = 0 AND open_time IS NOT NULL AND close_time IS NOT NULL
            AND open_time >= '00:00:00' AND close_time < '24:00:00' AND open_time < close_time
            AND ((break_start IS NULL AND break_end IS NULL)
                OR (break_start IS NOT NULL AND break_end IS NOT NULL
                    AND open_time <= break_start AND break_start < break_end AND break_end <= close_time))))
);
