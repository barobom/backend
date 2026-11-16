-- 병원 담당자가 지정한 날짜 단위 임시 휴무를 저장한다. 정기 휴무는 hospital_operating_hours가 담당한다.
CREATE TABLE barobom.hospital_closures (
    id CHAR(36) NOT NULL,
    hospital_id CHAR(36) NOT NULL,
    -- Asia/Seoul 기준의 진료 날짜이며 UTC로 이동시키지 않는다.
    closure_date DATE NOT NULL,
    reason VARCHAR(100),
    created_by CHAR(36) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_hospital_closures_hospital FOREIGN KEY (hospital_id) REFERENCES barobom.hospitals(id),
    CONSTRAINT fk_hospital_closures_creator FOREIGN KEY (created_by) REFERENCES barobom.user_accounts(id),
    -- 같은 병원의 같은 날짜는 한 번만 휴무로 지정한다. 동시 추가의 마지막 방어선이다.
    CONSTRAINT uk_hospital_closures_date UNIQUE (hospital_id, closure_date),
    -- 사유는 생략할 수 있지만 공백만 저장하지 않는다.
    CONSTRAINT chk_hospital_closures_reason CHECK (reason IS NULL OR CHAR_LENGTH(TRIM(reason)) > 0)
);
