# MySQL 8.4 전환

사용자 확정 DB는 MySQL이다. 이전 PostgreSQL 기반 검증은 당시 구성에 대한 역사적 증거이며 현재 DB 지원을 의미하지 않는다. 현재 드라이버·Flyway 확장·Compose·CI·운영 DB는 MySQL로 통일한다.

로컬과 CI는 mysql:8.4 이미지, GCP는 MYSQL_8_4를 사용한다. UUID는 CHAR(36), 생성 시각은 UTC TIMESTAMP(6), 이메일은 소문자 정규화 후 구분 가능한 collation으로 저장한다. 중복 이메일은 MySQL 오류 1062/SQLState 23000에서만 409로 변환한다.

PostgreSQL 데이터 이관 작업은 없다. 이전 DB에는 실제 환자 데이터가 없으며 이전 프로젝트는 사용자의 별도 승인에 따라 정리한다.
