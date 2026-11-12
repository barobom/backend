-- Only approved hospitals are stored here. Address geocoding belongs to the web client.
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

-- V2 generated this third, unnamed CHECK for the hospital role/ID relationship.
-- Pending hospital accounts now have the hospital role but no hospital ID yet.
ALTER TABLE barobom.user_accounts
    DROP CHECK user_accounts_chk_3,
    ADD COLUMN phone_number VARCHAR(20),
    ADD COLUMN terms_version VARCHAR(30),
    ADD COLUMN terms_agreed_at TIMESTAMP(6) NULL,
    ADD COLUMN privacy_version VARCHAR(30),
    ADD COLUMN privacy_agreed_at TIMESTAMP(6) NULL,
    ADD COLUMN updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    ADD CONSTRAINT chk_accounts_hospital_role CHECK (role = 'HOSPITAL_ADMIN' OR hospital_id IS NULL),
    ADD CONSTRAINT chk_accounts_terms_pair CHECK (
        (terms_version IS NULL AND terms_agreed_at IS NULL)
        OR (terms_version IS NOT NULL AND terms_agreed_at IS NOT NULL)),
    ADD CONSTRAINT chk_accounts_privacy_pair CHECK (
        (privacy_version IS NULL AND privacy_agreed_at IS NULL)
        OR (privacy_version IS NOT NULL AND privacy_agreed_at IS NOT NULL)),
    ADD CONSTRAINT fk_accounts_hospital FOREIGN KEY (hospital_id) REFERENCES barobom.hospitals(id);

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
    CONSTRAINT chk_operating_hours_times CHECK (
        (closed = 1 AND open_time IS NULL AND close_time IS NULL AND break_start IS NULL AND break_end IS NULL)
        OR (closed = 0 AND open_time IS NOT NULL AND close_time IS NOT NULL
            AND open_time >= '00:00:00' AND close_time < '24:00:00' AND open_time < close_time
            AND ((break_start IS NULL AND break_end IS NULL)
                OR (break_start IS NOT NULL AND break_end IS NOT NULL
                    AND open_time <= break_start AND break_start < break_end AND break_end <= close_time))))
);
