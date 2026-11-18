-- 프론트(카카오 주소 검색)가 변환한 WGS84 좌표를 신청서와 실제 병원에 저장한다. 서버는 주소를 좌표로 변환하지 않는다.
-- 이 마이그레이션 이전의 병원·신청서는 좌표가 없으므로 NULL을 허용한다. 좌표가 없는 병원은 지도 탐색에 나오지 않는다.
ALTER TABLE barobom.hospital_signup_applications
    ADD COLUMN latitude DECIMAL(10, 7) NULL,
    ADD COLUMN longitude DECIMAL(10, 7) NULL,
    -- 위도·경도는 둘 다 있거나 둘 다 없어야 하며 WGS84 범위 안이어야 한다.
    -- 한쪽만 NULL이면 범위 비교가 UNKNOWN이 되어 CHECK를 통과하므로 IS NOT NULL을 명시한다.
    ADD CONSTRAINT chk_applications_coordinates CHECK (
        (latitude IS NULL AND longitude IS NULL)
        OR (latitude IS NOT NULL AND longitude IS NOT NULL
            AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180));

ALTER TABLE barobom.hospitals
    ADD COLUMN latitude DECIMAL(10, 7) NULL,
    ADD COLUMN longitude DECIMAL(10, 7) NULL,
    ADD CONSTRAINT chk_hospitals_coordinates CHECK (
        (latitude IS NULL AND longitude IS NULL)
        OR (latitude IS NOT NULL AND longitude IS NOT NULL
            AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180)),
    -- 지도 영역(위도·경도 범위) 조회에 사용한다.
    ADD INDEX idx_hospitals_coordinates (latitude, longitude);
