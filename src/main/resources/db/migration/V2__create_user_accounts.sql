CREATE TABLE barobom.user_accounts (
    id UUID PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    name VARCHAR(50) NOT NULL,
    role VARCHAR(32) NOT NULL CHECK (role IN ('PATIENT', 'HOSPITAL_ADMIN', 'SYSTEM_ADMIN')),
    hospital_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (email = lower(trim(email))),
    CHECK ((role = 'HOSPITAL_ADMIN' AND hospital_id IS NOT NULL)
        OR (role <> 'HOSPITAL_ADMIN' AND hospital_id IS NULL))
);
