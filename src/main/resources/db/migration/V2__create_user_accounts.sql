CREATE TABLE barobom.user_accounts (
    id CHAR(36) PRIMARY KEY,
    email VARCHAR(254) COLLATE utf8mb4_0900_as_cs NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    name VARCHAR(50) NOT NULL,
    role VARCHAR(32) NOT NULL CHECK (role IN ('PATIENT', 'HOSPITAL_ADMIN', 'SYSTEM_ADMIN')),
    hospital_id CHAR(36),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CHECK (email = lower(trim(email))),
    CHECK ((role = 'HOSPITAL_ADMIN' AND hospital_id IS NOT NULL)
        OR (role <> 'HOSPITAL_ADMIN' AND hospital_id IS NULL))
);
