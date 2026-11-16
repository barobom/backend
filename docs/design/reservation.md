# 예약

환자가 병원의 날짜별 예약 가능 칸을 보고 30분 칸 하나를 예약·일정 변경·취소한다. 예약자는 인증된 PATIENT 계정이며 요청으로 받지 않는다. 병원 담당자는 소속 병원의 하루 목록·월간 달력을 보고 내원·진료 완료·미내원을 처리한다.

## API

| 메서드·경로 | 역할 | 성공 |
|---|---|---|
| GET /api/v1/hospitals/{hospitalId}/availability?date= | 날짜별 30분 칸과 예약 가능 여부 | 200 |
| POST /api/v1/patient/reservations | 예약 생성 (`Idempotency-Key` 헤더 필수) | 201 |
| GET /api/v1/patient/reservations?period=UPCOMING\|PAST&page&size | 내 예약 목록 | 200 |
| GET /api/v1/patient/reservations/{id} | 내 예약 상세 | 200 |
| PATCH /api/v1/patient/reservations/{id}/schedule | 일정 변경 (`expectedVersion`) | 200 |
| POST /api/v1/patient/reservations/{id}/cancel | 취소 (`expectedVersion`) | 200 |

| GET /api/v1/hospital/reservations?date=&status= | 병원: 하루 예약(시간순)과 summary | 200 |
| PATCH /api/v1/hospital/reservations/{id}/status | 병원: 내원·진료 완료·미내원 (`expectedVersion`, 완료 시 `memo`) | 200 |
| GET /api/v1/hospital/calendar?month=YYYY-MM | 병원: 월 전체 날짜별 건수·휴무 | 200 |

`/api/v1/hospitals/**`와 `/api/v1/patient/**`는 ACTIVE 환자만, `/api/v1/hospital/**`는 승인·소속이 확인된 ACTIVE 병원 담당자만 쓴다. 병원 기능의 병원 ID는 인증 정보의 소속 병원이며, 다른 병원의 예약 ID는 404다.

## 병원 화면

- 하루 목록은 시간순이며 취소된 예약도 포함한다. `summary.total`은 취소가 아닌 건수, `rescheduled`는 그중 일정을 변경한 건수, `cancelled`는 그날 취소된 건수다. `status` 필터는 목록만 거르고 summary는 그대로다.
- 항목: 시작·종료(HH:mm), 30분, 환자 ID·이름, 마스킹 연락처(`010-****-0000`), `isFirstVisit`, 상태, 직전 날짜·시각, 증상, 진료 메모, version. `isFirstVisit`은 이 병원에서 이 예약 전에 `COMPLETED`된 예약이 없으면 true다.
- 달력은 `GROUP BY reservation_date` 한 번으로 취소 제외 건수와 취소 건수를 구하고, 정기 휴무 요일·임시 휴무 날짜는 `closed=true`다.
- 병원 쪽 예약 취소는 제공하지 않는다.

## 소속 환자

| 메서드·경로 | 역할 |
|---|---|
| GET /api/v1/hospital/patients?keyword&page&size | 이 병원에 예약한 적 있는 환자(취소만 있는 환자 포함)를 최근 예약일 순으로 |
| GET /api/v1/hospital/patients/{patientId}/reservations?page&size | 그 환자의 이 병원 예약·진료 이력(메모 포함)을 최근 순으로 |

- 환자 목록은 `reservations`에서 `DISTINCT patient_account_id`를 페이지로 뽑고, 계정·이 병원 예약 통계는 IN 조회 한 번씩으로 붙인다. keyword는 이름 부분 검색(최대 100자, `%`·`_`는 일반 문자)이다.
- 항목: 환자 ID·이름·마스킹 연락처, `reservationCount`(이 병원 취소 제외), `lastReservationAt`(이 병원 최근 예약 시작, 취소 포함), `isFirstVisit`(이 병원 진료 완료 없음).
- 이력은 이 병원 예약만 담는다. 다른 병원 예약은 절대 포함하지 않으며, 이 병원에 예약한 적 없는 환자 ID는 404 `PATIENT_NOT_FOUND`다. 전체 회원 목록 접근은 제공하지 않는다.
- 관리자 회원 목록(`GET /api/v1/admin/patients`)의 `reservationCount`는 모든 병원의 취소 제외 예약 수이며 목록 환자 ID를 IN으로 묶은 집계 한 번으로 구한다.

## 칸 계산 (`SlotCalculator`)

DB·시계에 의존하지 않는 순수 클래스이며 단위 테스트를 여기에 집중한다.

- 칸은 그 요일 진료 시작 시각부터 30분 간격이다. 한 칸 정원은 1명이다.
- 오늘(Asia/Seoul)부터 14일째(오늘+13)까지만 예약할 수 있다.
- 판정 우선순위: 지난 날짜 `PAST` → 14일 밖 `OUT_OF_RANGE` → 임시 휴무 `TEMPORARY_CLOSED` → 점심과 겹침 `LUNCH` → 진료 종료 초과 `OUTSIDE_HOURS` → 오늘 이미 시작한 칸 `PAST` → 예약됨 `FULL` → `OPEN`.
- 정기 휴무 요일은 `closed=true`이고 칸이 없다. 임시 휴무일은 `closed=true`이고 모든 칸이 `TEMPORARY_CLOSED`다.
- 칸 경계가 아닌 시각(예: 10:15, 초가 있는 시각)은 `OUTSIDE_HOURS`로 거부한다.
- 일정 변경 화면은 자기 예약 칸을 비어 있는 것으로 계산한다.

## 상태

`CONFIRMED`, `CHECKED_IN`, `COMPLETED`, `CANCELLED`, `NO_SHOW` (draft enum).

- 환자는 `CONFIRMED`이고 진료 시각 전인 예약만 일정 변경·취소한다. 그 외는 409 `INVALID_STATUS_TRANSITION`이다.
- 이미 `CANCELLED`인 예약을 다시 취소하면 기존 기록을 유지하고 200을 반환한다. 취소된 예약은 삭제하지 않는다.
- 병원 쪽 전이: `CONFIRMED → CHECKED_IN → COMPLETED`, `NO_SHOW`는 진료 시각이 지난 `CONFIRMED`에서만. 진료 완료에는 메모가 필수이고 그 외 전이에는 메모를 받지 않는다. 같은 상태 재요청은 기존 기록 그대로 200, 그 외 전이(확정·취소로 되돌리기 포함)는 409 `INVALID_STATUS_TRANSITION`이다. 상태 변경은 예약 행을 잠그고 `expectedVersion`을 확인한다.

## 동시성

1. **Idempotency-Key**: 같은 환자·같은 키의 예약이 있으면 요청 본문(병원·시작 순간·증상)의 SHA-256을 비교해 같으면 기존 예약을 201로 반환하고 다르면 409 `IDEMPOTENCY_KEY_REUSED`다. 키는 `UNIQUE(patient_account_id, idempotency_key)`로 영구 보관한다.
2. **병원 행 잠금**: 예약 생성·일정 변경과 병원의 운영 일정 변경·임시 휴무 추가는 모두 병원 행을 `PESSIMISTIC_WRITE`로 먼저 잠근다. 잠금 순서는 항상 병원 → 예약이다. 잠금 뒤 같은 키를 다시 확인하고, 칸을 다시 검사한다.
3. **UNIQUE(active_slot, reservation_date, start_time)**: `active_slot`은 취소되지 않은 예약만 병원 ID를 갖는 생성 컬럼이다. 같은 칸의 활성 예약은 1건뿐이며 취소된 예약은 제약에서 빠진다. 위반은 409 `SLOT_NOT_AVAILABLE`로 바꾼다.
4. **버전**: 일정 변경·취소는 `expectedVersion`을 받는다. API 버전은 1부터 시작한다(DB `@Version` 값 + 1). 다르면 409 `CONCURRENT_MODIFICATION`이다.

## 운영 일정과의 관계

병원이 운영 일정을 바꾸거나 임시 휴무를 추가할 때, 아직 시작하지 않은 확정 예약이 새 일정의 진료 시간·점심과 맞지 않거나 그날에 있으면 409 `RESERVATION_CONFLICT`로 거부한다. 예약은 자동 취소하지 않는다.

## 응답과 개인정보

- 시각은 `+09:00` 오프셋이 있는 ISO 8601이다(`startsAt`, `endsAt`, `previousStartsAt`).
- 목록·상세: `reservationId`, `status`, `startsAt`, `endsAt`, `hospitalId`, `hospitalName`, `departmentCode`, `hospitalAddress`, `isToday`, `version`. 상세에만 `symptom`, `previousStartsAt`, `cancelReason`.
- 진료 메모(`memo`)·예약자 ID·Idempotency-Key는 환자 응답에 넣지 않는다. 진료 메모는 소속 병원 담당자 응답에만 있다. 다른 환자의 예약은 존재 여부를 알리지 않고 404 `RESERVATION_NOT_FOUND`다.

## 저장 (V7 `reservations`)

진료 날짜(DATE)·시작·종료(TIME, Asia/Seoul 벽시계), 증상, 상태와 마지막 처리자·시각, 직전 일정·변경자·시각, 취소 사유, 진료 메모와 작성자·시각(병원 기능용), Idempotency-Key와 본문 해시, `version`, `active_slot`(생성 컬럼), 생성·수정 시각. 처리자·시각 쌍, 직전 일정 쌍, 상태 값, 시작<종료를 CHECK로 제약한다. 인덱스는 병원·날짜·시각과 환자·날짜다.

## 오류

| HTTP·code | 상황 |
|---|---|
| 400 INVALID_REQUEST | 형식 오류, Idempotency-Key 누락·형식, 같은 시간으로 변경, period·page·size 오류 |
| 400 RESERVATION_SLOT_UNAVAILABLE | 휴무·점심·진료 시간 밖·칸 경계 아님·지난 시각·14일 밖 |
| 404 HOSPITAL_NOT_FOUND | 없거나 이용 정지된 병원 |
| 404 RESERVATION_NOT_FOUND | 없거나 본인 예약이 아님 |
| 409 SLOT_NOT_AVAILABLE | 같은 칸에 활성 예약이 있음 |
| 409 CONCURRENT_MODIFICATION | expectedVersion 불일치 |
| 409 INVALID_STATUS_TRANSITION | 확정이 아니거나 진료 시각이 지난 예약의 변경·취소 |
| 409 IDEMPOTENCY_KEY_REUSED | 같은 키로 다른 본문 |
| 409 RESERVATION_CONFLICT | 운영 일정 변경·임시 휴무가 확정 예약과 충돌 |

409 코드 세 개(`SLOT_NOT_AVAILABLE`, `CONCURRENT_MODIFICATION`, `INVALID_STATUS_TRANSITION`)는 draft에 이미 정의된 이름을 따른다.
