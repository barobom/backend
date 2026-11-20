# 회원가입·병원 승인 데이터 기반

로컬·CI·GCP 개발 VM은 MySQL 8.4를 사용한다. UUID는 CHAR(36), 시각은 UTC TIMESTAMP(6)로 저장한다. Flyway가 스키마를 변경하고 Hibernate는 `ddl-auto=validate`로 매핑을 확인한다. 적용된 V1~V4는 수정하지 않고 V5로 환자 계정 이용 상태를 확장한다.

## 테이블과 관계

| 테이블 | 역할 | 관계·주요 제약 |
|---|---|---|
| user_accounts | 환자·병원·플랫폼 관리자 공통 계정 | 이메일 UNIQUE, hospital_id → hospitals.id |
| hospitals | 승인된 병원의 운영 정보 | 사업자등록번호 UNIQUE |
| hospital_signup_applications | 신청 당시 병원 정보와 심사 결과 | 신청자 계정 UNIQUE, 검토자·승인 병원 FK, 상태/생성 시각 인덱스 |
| hospital_application_hours | 신청 당시 요일별 운영 일정 | (application_id, day_of_week) 복합 PK |
| hospital_operating_hours | 승인 후 실제 요일별 운영 일정 | (hospital_id, day_of_week) 복합 PK |

기술 테이블 `flyway_schema_history`는 Flyway가 관리한다. 신청서의 비밀번호는 별도로 저장하지 않는다. 비밀번호 해시는 `user_accounts`에만 저장한다.

병원 정보는 병원명, 진료과 코드, 사업자등록번호, 대표 전화, 기본 주소와 상세 주소, WGS84 위도·경도를 가진다. 좌표는 React가 카카오 주소 검색으로 변환해 가입 신청에 함께 보내고, 서버는 받은 값을 `DECIMAL(10,7)`로 저장만 한다. 승인할 때 신청서의 좌표를 실제 병원으로 복사한다. 백엔드 카카오 키·SDK·지오코딩 호출은 필요하지 않다.

V8은 `hospitals`·`hospital_signup_applications`에 `latitude`·`longitude`(NULL 허용)를 추가한다. 둘 다 있거나 둘 다 NULL이어야 하고 위도 -90~90, 경도 -180~180을 CHECK로 제약한다. V8 이전의 병원·신청서는 좌표가 NULL이며 지도 범위 조회용 `hospitals (latitude, longitude)` 인덱스를 둔다. 새 신청은 API에서 좌표를 필수로 받는다.

V9는 `reservations`에 취소 주체 `cancelled_by_role`(`PATIENT`·`HOSPITAL`, NULL 허용)을 추가한다. 취소된 예약만 값을 가지도록 CHECK로 제약하고, 기존 취소 행은 처리자(`status_changed_by`)가 예약 환자 본인이면 PATIENT, 그 외에는 HOSPITAL로 채운다.

## 계정과 신청 상태

역할은 기존 `PATIENT`, `HOSPITAL_ADMIN`, `SYSTEM_ADMIN` 세 개를 유지한다. 병원 신청 상태는 `PENDING`, `APPROVED`, `REJECTED`로 분리한다.

- 승인 전 병원 계정은 `HOSPITAL_ADMIN`이면서 `hospital_id=NULL`일 수 있다. 병원 역할만으로 승인 여부를 판단하면 안 된다.
- 환자·플랫폼 관리자의 hospital_id는 NULL이어야 한다. 연결된 병원 ID는 실제 존재해야 한다.
- 계정의 전화번호, 약관/개인정보 동의 버전·시각, 수정 시각을 추가한다. 이전 계정에 실제 정보가 없으므로 전화번호와 동의 정보는 NULL을 허용하며 임의로 보완하지 않는다. 동의 버전과 시각은 둘 다 NULL이거나 둘 다 있어야 한다.
- 신청은 계정당 한 건이다. PENDING에는 검토 결과가 없어야 하며 APPROVED에는 검토자·시각·승인 병원이, REJECTED에는 검토자·시각·공백이 아닌 반려 사유가 필요하다.
- FK는 계정의 존재를 보장한다. 승인 서비스는 잠근 신청자·검토자의 현재 역할과 소속을 확인한 뒤 같은 트랜잭션에서 병원·일정·계정 연결·심사 결과를 저장한다.

## 운영 일정

요일은 월요일=1부터 일요일=7까지다. 동일 부모·요일 중복을 금지한다. 휴무일에는 모든 시간이 NULL이어야 하고, 진료일에는 00:00 이상·24:00 미만 범위에서 시작 < 종료를 만족해야 한다. 점심시간은 둘 다 생략하거나 진료 시간 안의 시작 < 종료 구간이어야 한다.

진료·점심 시각은 한국 병원의 벽시계 시각이며 UTC로 이동시키지 않는다. LocalTime은 JDBC 4.2 직접 매핑으로 TIME에 저장해 JVM이 UTC·Asia/Seoul·America/Los_Angeles여도 입력과 실제 컬럼 값이 같도록 한다. 기존 비UTC JVM의 기본 매핑은 시각을 이동시킬 수 있어 이를 보완했다. 기존 저장 행을 일괄 변환하는 마이그레이션은 하지 않으며, 그런 로컬 개발 데이터가 있다면 입력 당시 시각과 대조해야 한다. 신청·심사 시각인 Instant는 기존처럼 UTC TIMESTAMP(6)를 사용한다.

DB는 행 단위 제약을 보장한다. 병원 가입 서비스는 월~일 7행을 검증해 저장하고, 승인 서비스는 일정 7행을 확인해 실제 운영 일정에 복사한다. 승인 후 변경은 실제 운영 일정에 적용하며 신청 당시 스냅샷은 보존한다. 승인 후 일정 변경과 날짜 단위 임시 휴무는 아래 V6와 [병원 운영 일정·임시 휴무](hospital-schedule.md)를 따른다.

## 적용과 검증

V3는 신규 병원을 먼저 생성하고 계정 제약·외래 키를 변경한 뒤 신청·일정 테이블을 만든다. V2에서 MySQL이 생성한 `user_accounts_chk_3`를 승인 대기를 허용하는 이름 있는 제약으로 교체한다. 이전 제약 이름과 업그레이드는 원본 V1·V2를 실행한 실제 MySQL 테스트로 검증한다.

기존 DB에 실재하지 않는 hospital_id가 있다면 FK 추가가 실패한다. 그런 행을 자동 삭제하거나 가짜 병원을 만들지 않는다. MySQL DDL 전체가 하나의 트랜잭션으로 롤백된다고 가정하지 않으며, 적용 실패 시 부분 적용 여부와 Flyway 이력을 확인해서 원인을 보완해야 한다.

검증은 `python3 scripts/verify.py <실행-ID>`로 실행한다. 일반 통합 테스트는 실행기가 소유한 임시 MySQL에서 동작하고, 업그레이드 테스트는 별도의 임시 MySQL 컨테이너에서 원본 V2부터 가상 계정을 준비하고 V3·V4·V5를 적용한다. 기존 세 역할 계정의 ACTIVE 기본값과 V4에서 이미 정지한 병원 정보의 보존을 확인한다. 각 컨테이너는 생성한 실행에서 정리한다. 로그·결과 JSON은 별도 파일이나 Git 아티팩트로 보관하지 않는다.

병원 가입 신청은 이 저장 모델을 사용해 계정·신청서·일정 7행을 한 트랜잭션으로 저장한다. 신청 시 실제 hospitals·hospital_operating_hours는 만들지 않는다. 같은 사업자 번호의 다른 이메일 신청은 대기 상태로 접수할 수 있으며, 이미 승인된 병원이 있으면 접수를 거절한다. 승인 시 사업자 중복은 사전 조회와 hospitals의 UNIQUE 제약으로 최종 확인한다. 같은 신청은 행 잠금으로 한 번만 처리하고 다른 신청의 동일 사업자 동시 승인도 한 곳만 성공한다. 신규 마이그레이션은 추가하지 않는다.

## 병원 이용 상태 확장 (V4)

기존 V1~V3는 유지하고 `V4__add_hospital_status.sql`을 추가한다. 신규 테이블은 없다.

| 테이블 | 추가 컬럼 | 역할 |
|---|---|---|
| hospitals | status | ACTIVE·SUSPENDED. 기존·신규 승인 병원의 기본값은 ACTIVE |
| hospitals | status_changed_by | 마지막 정지·해제를 처리한 user_accounts 관리자 ID. 처리 전 null |
| hospitals | status_changed_at | 마지막 처리 UTC 시각. 처리 전 null |

가입 심사 상태는 hospital_signup_applications.status에 그대로 두며 정지로 변경하지 않는다. 상태 범위·처리자/시각 쌍·처리자 FK를 DB에서 검사하고 병원명·ID 정렬용 인덱스를 추가한다. 전체 변경 이력·예약 테이블은 추가하지 않는다. 환자 계정 정지는 다음 V5 확장을 따른다. 자세한 규칙은 [관리자 병원 관리](hospital-management.md)를 따른다.

## 환자 계정 이용 상태 확장 (V5)

| 테이블 | 추가 컬럼 | 역할 |
|---|---|---|
| user_accounts | status | ACTIVE·SUSPENDED. 기존·신규 계정 기본값 ACTIVE |
| user_accounts | status_changed_by | 마지막 정지·해제를 처리한 user_accounts 관리자 ID. 처리 전 null |
| user_accounts | status_changed_at | 마지막 처리 UTC 시각. 처리 전 null |

신규 테이블은 없다. 상태·처리 기록 쌍·처리자 FK를 검사하고 병원·관리자 계정은 ACTIVE 및 빈 처리 기록으로 제한한다. role·created_at·id 인덱스로 환자 최근 가입순 조회를 지원한다. 병원 자체 정지는 hospitals.status를 유지한다. 자세한 규칙은 [관리자 회원 관리](patient-management.md)를 따른다.

## 병원 임시 휴무 (V6)

V1~V5는 유지하고 `V6__add_hospital_closures.sql`로 신규 테이블 하나를 추가한다.

| 컬럼 | 역할·제약 |
|---|---|
| id | CHAR(36) PK |
| hospital_id | hospitals.id FK |
| closure_date | Asia/Seoul 진료 날짜(DATE). UTC로 이동시키지 않음 |
| reason | 선택 사유 VARCHAR(100). 공백만인 값은 CHECK로 금지 |
| created_by | 휴무를 지정한 user_accounts.id FK |
| created_at | 지정 UTC 시각 TIMESTAMP(6) |

`UNIQUE(hospital_id, closure_date)`로 같은 병원의 같은 날짜를 한 번만 휴무로 지정한다. 시간 단위 부분 휴무는 저장하지 않는다. 엔티티는 병원·작성자 UUID 값만 보관하고 FK는 SQL에만 둔다. 정기 휴무는 기존 hospital_operating_hours.closed를 사용한다.

## 예약 (V7)

`V7__create_reservations.sql`로 `reservations` 테이블을 추가한다. 진료 날짜·시각은 Asia/Seoul 벽시계 값(DATE·TIME)이고 기록 시각은 UTC TIMESTAMP(6)다. 병원·환자·처리자는 user_accounts·hospitals FK이며 엔티티는 UUID 값만 보관한다.

- `active_slot`은 `CASE WHEN status <> 'CANCELLED' THEN hospital_id END`로 만든 STORED 생성 컬럼이다. `UNIQUE(active_slot, reservation_date, start_time)`로 취소되지 않은 예약을 칸당 1건으로 제한한다. JPA는 이 컬럼을 매핑하지 않는다.
- `UNIQUE(patient_account_id, idempotency_key)`로 예약 생성을 멱등하게 한다. 같은 키의 본문 비교용 SHA-256(`idempotency_fingerprint`)을 함께 저장한다.
- `version`은 낙관적 잠금 값이다. 상태 값, 처리자·시각 쌍, 직전 일정 쌍, 메모·작성자 쌍, 시작<종료를 CHECK로 제약한다.
- 진료 메모 컬럼은 병원 담당자 기능용이며 환자 응답에 쓰지 않는다.

자세한 규칙은 [예약](reservation.md)을 따른다.
