# 예약

환자가 병원의 날짜별 예약 가능 칸을 보고 30분 칸 하나를 예약·일정 변경·취소한다. 예약자는 인증된 PATIENT 계정이며 요청으로 받지 않는다. 병원 담당자는 소속 병원의 예약 상세·예약 가능 시간·일정 변경·취소, 하루 목록·월간 달력, 내원·진료 완료·미내원을 관리한다.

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
| GET /api/v1/hospital/reservations/{id} | 병원: 소속 예약 상세(하루 목록 항목과 같은 형식) | 200 |
| GET /api/v1/hospital/availability?date=&excludeReservationId= | 병원: 소속 병원의 날짜별 칸(일정 변경 화면용) | 200 |
| PATCH /api/v1/hospital/reservations/{id}/schedule | 병원: 소속 예약 일정 변경 (`startsAt`, `expectedVersion`) | 200 |
| POST /api/v1/hospital/reservations/{id}/cancel | 병원: 소속 예약 취소 (`expectedVersion`, 선택 `reason`) | 200 |
| PATCH /api/v1/hospital/reservations/{id}/status | 병원: 내원·진료 완료·미내원 (`expectedVersion`, 완료 시 `memo`) | 200 |
| GET /api/v1/hospital/calendar?month=YYYY-MM | 병원: 월 전체 날짜별 건수·휴무 | 200 |

`/api/v1/hospitals/**`와 `/api/v1/patient/**`는 ACTIVE 환자만, `/api/v1/hospital/**`는 승인·소속이 확인된 ACTIVE 병원 담당자만 쓴다. 병원 기능의 병원 ID는 인증 정보의 소속 병원이며, 다른 병원의 예약 ID는 404다.

## 병원 화면

- 하루 목록은 시간순이며 취소된 예약도 포함한다. `summary.total`은 취소가 아닌 건수, `rescheduled`는 그중 일정을 변경한 건수, `cancelled`는 그날 취소된 건수다. `status` 필터는 목록만 거르고 summary는 그대로다.
- 항목: 시작·종료(HH:mm), 30분, 환자 ID·이름, 마스킹 연락처(`010-****-0000`), `isFirstVisit`, 상태, 직전 날짜·시각, 증상, 진료 메모와 작성 시각(`memoWrittenAt`, +09:00), cancelReason, cancelledBy, version. `isFirstVisit`은 이 병원에서 이 예약 전에 `COMPLETED`된 예약이 없으면 true다.
- 달력은 `GROUP BY reservation_date` 한 번으로 취소 제외 건수와 취소 건수를 구하고, 정기 휴무 요일·임시 휴무 날짜는 `closed=true`다.
- 병원의 일정 변경·취소는 아래 전용 API를 사용한다. 진료 상태 API에 CANCELLED를 보내면 기존처럼 409다.

## 병원의 예약 일정 변경·취소

승인·소속이 확인된 ACTIVE 병원 담당자만 자기 병원의 예약을 처리한다. 요청은 예약 UUID와 본문만 받으며 hospitalId·patientId·처리자·처리 시각은 입력받지 않는다. 다른 병원의 예약과 없는 예약은 모두 404 RESERVATION_NOT_FOUND다. 소속 조건을 DB 잠금 조회에 포함해 다른 병원 예약을 반환하지 않는다.

- 일정 변경: `PATCH /api/v1/hospital/reservations/{reservationId}/schedule`, 본문은 `startsAt`, `expectedVersion`이다.
- 취소: `POST /api/v1/hospital/reservations/{reservationId}/cancel`, 본문은 `expectedVersion`, 선택 `reason`이다. 사유는 최대 200자이며 공백을 제거하고 빈 값은 null로 바꾼다.
- 두 기능 모두 진료 시작 전 CONFIRMED만 처리한다. CHECKED_IN·COMPLETED·NO_SHOW와 시작한 예약은 409 INVALID_STATUS_TRANSITION이다. 이미 CANCELLED인 예약의 취소 재요청은 유효한 입력 형식이면 최초 처리자·사유·시각·버전을 유지하고 200을 반환한다.
- 일정 변경은 환자와 같은 14일·30분·진료 시간·점심·정기/임시 휴무·중복 규칙으로 검사한다. 현재와 같은 시각은 400 INVALID_REQUEST, 이미 예약된 칸은 409 SLOT_NOT_AVAILABLE이다.
- 두 요청의 성공 응답은 기존 병원 예약 모델 `HospitalReservation`이다. `date`, `startTime`·`endTime`(HH:mm), 직전 일정, 마스킹 연락처, status, cancelReason, cancelledBy, 최신 version을 포함한다. 환자용 응답과 혼동하지 않는다.
- 입력 모양이 같으므로 Swagger에서 환자와 `ReservationReschedule`·`ReservationCancel` 요청 모델을 공유한다. 병원 ID·환자 ID를 추가하지 않는다. 실제 실행 계약은 `/v3/api-docs`가 기준이다.

변경은 같은 예약 ID에 직전 날짜·시각과 담당자 계정·시각을 기록한다. 취소도 예약을 삭제하지 않고 담당자 계정·시각·사유와 취소 주체(`HOSPITAL`)를 기록하며 칸을 비운다. 기존 환자·병원·증상·진료 메모는 유지한다.

환자와 병원의 일정 변경·취소는 같은 공통 처리(`ReservationChanges`)로 버전·상태·칸을 검사하고 저장한다. 각 서비스는 권한·소속 확인, 병원 → 예약 순서의 잠금, 응답 변환만 다르게 한다.

프론트는 조회한 version을 expectedVersion으로 보낸다. 성공하면 예약 항목·날짜별 목록·달력을 다시 읽고, 날짜를 옮겼다면 기존 날짜와 새 날짜 모두 갱신한다. 환자 본인 조회에도 같은 변경 결과가 보인다. 409 CONCURRENT_MODIFICATION이면 최신 데이터를 읽어 안내하고 이전 버전의 요청을 자동 반복하지 않는다.

## 병원 예약 상세·예약 가능 시간

- 상세: `GET /api/v1/hospital/reservations/{reservationId}`는 하루 목록 항목과 같은 `HospitalReservation`을 반환한다. 증상·초진 여부·마스킹 연락처·진료 메모와 작성 시각·직전 일정·cancelledBy·cancelReason·version을 포함한다. 시각 형식은 다른 병원 API와 같은 `date` + `startTime`(HH:mm)이다.
- 예약 가능 시간: `GET /api/v1/hospital/availability?date=&excludeReservationId=`는 환자용 `/api/v1/hospitals/{id}/availability`와 같은 칸 계산·응답(`ReservationAvailability`)이다. 병원 담당자가 환자용 경로를 호출하지 않도록 `/hospital/**` 아래에 둔다. `excludeReservationId`가 있으면 그 예약의 현재 칸을 빈 칸으로 계산한다.
- 두 API 모두 소속 병원 예약만 다룬다. 없거나 다른 병원의 예약 ID는 404 `RESERVATION_NOT_FOUND`다.

## 취소 주체

`cancelledBy`는 `PATIENT`(환자 본인 취소) 또는 `HOSPITAL`(병원 취소)이고 취소되지 않았으면 null이다. 환자 화면은 HOSPITAL이면 “병원에서 취소한 예약”, 병원 환자 이력은 “환자 취소/병원 취소”로 표시한다. 환자 예약 목록·상세, 병원 예약 항목(하루 목록·상세·변경·취소 응답·환자 이력)에 들어간다. 실제 처리 계정은 기존처럼 `status_changed_by`에 남는다.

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
- 일정 변경 화면은 자기 예약 칸을 비어 있는 것으로 계산한다. 병원 화면은 `excludeReservationId`로 같은 계산을 요청한다.

## 상태

`CONFIRMED`, `CHECKED_IN`, `COMPLETED`, `CANCELLED`, `NO_SHOW` (draft enum).

- 환자와 병원 담당자는 `CONFIRMED`이고 진료 시각 전인 예약만 일정 변경·취소한다. 그 외는 409 `INVALID_STATUS_TRANSITION`이다.
- 이미 `CANCELLED`인 예약을 다시 취소하면 기존 기록을 유지하고 200을 반환한다. 취소된 예약은 삭제하지 않는다.
- 병원 진료 상태 API의 전이: `CONFIRMED → CHECKED_IN → COMPLETED`, `NO_SHOW`는 진료 시각이 지난 `CONFIRMED`에서만. 진료 완료에는 메모가 필수이고 그 외 전이에는 메모를 받지 않는다. 같은 상태 재요청은 기존 기록 그대로 200, 그 외 전이(확정·취소 요청 포함)는 409 `INVALID_STATUS_TRANSITION`이다. 취소는 위 전용 API로 처리한다. 진료 상태 변경은 예약 행을 잠그고 `expectedVersion`을 확인한다.

## 동시성

1. **Idempotency-Key**: 같은 환자·같은 키의 예약이 있으면 요청 본문(병원·시작 순간·증상)의 SHA-256을 비교해 같으면 기존 예약을 201로 반환하고 다르면 409 `IDEMPOTENCY_KEY_REUSED`다. 키는 `UNIQUE(patient_account_id, idempotency_key)`로 영구 보관한다.
2. **병원 행 잠금**: 예약 생성·환자/병원 일정 변경·병원 취소와 운영 일정 변경·임시 휴무 추가는 병원 행을 `PESSIMISTIC_WRITE`로 먼저 잠근다. 이 작업들의 잠금 순서는 병원 → 예약이다. 잠금 뒤 칸을 다시 검사하며 병원 관리 요청은 현재 이용 정지 여부도 재확인한다. 환자 일정 변경은 병원 ID만 먼저 읽고 예약 엔티티는 잠금 뒤 조회해 이전 버전을 재사용하지 않는다. 환자 취소·진료 상태 변경은 예약 행 잠금과 버전으로 충돌을 확인한다.
3. **UNIQUE(active_slot, reservation_date, start_time)**: `active_slot`은 취소되지 않은 예약만 병원 ID를 갖는 생성 컬럼이다. 같은 칸의 활성 예약은 1건뿐이며 취소된 예약은 제약에서 빠진다. 위반은 409 `SLOT_NOT_AVAILABLE`로 바꾼다.
4. **버전**: 일정 변경·취소는 `expectedVersion`을 받는다. API 버전은 1부터 시작한다(DB `@Version` 값 + 1). 다르면 409 `CONCURRENT_MODIFICATION`이다.

## 운영 일정과의 관계

병원이 운영 일정을 바꾸거나 임시 휴무를 추가할 때, 아직 시작하지 않은 확정 예약이 새 일정의 진료 시간·점심과 맞지 않거나 그날에 있으면 409 `RESERVATION_CONFLICT`로 거부한다. 예약은 자동 취소하지 않는다.

## 응답과 개인정보

- 시각은 `+09:00` 오프셋이 있는 ISO 8601이다(`startsAt`, `endsAt`, `previousStartsAt`).
- 목록·상세: `reservationId`, `status`, `startsAt`, `endsAt`, `hospitalId`, `hospitalName`, `departmentCode`, `hospitalAddress`, `isToday`, `version`, `cancelledBy`, `cancelReason`. 상세에만 `symptom`, `previousStartsAt`.
- 진료 메모(`memo`)·예약자 ID·Idempotency-Key는 환자 응답에 넣지 않는다. 진료 메모는 소속 병원 담당자 응답에만 있다. 다른 환자의 예약은 존재 여부를 알리지 않고 404 `RESERVATION_NOT_FOUND`다.

## 저장 (V7 `reservations`)

진료 날짜(DATE)·시작·종료(TIME, Asia/Seoul 벽시계), 증상, 상태와 마지막 처리자·시각, 직전 일정·변경자·시각, 취소 사유, 진료 메모와 작성자·시각(병원 기능용), Idempotency-Key와 본문 해시, `version`, `active_slot`(생성 컬럼), 생성·수정 시각. 처리자·시각 쌍, 직전 일정 쌍, 상태 값, 시작<종료를 CHECK로 제약한다. 인덱스는 병원·날짜·시각과 환자·날짜다.

V9는 취소 주체 `cancelled_by_role`(`PATIENT`·`HOSPITAL`, NULL 허용)을 추가한다. 취소된 예약만 값을 가지도록 CHECK로 제약한다. 기존 취소 행은 처리자가 예약 환자 본인이면 PATIENT, 그 외에는 HOSPITAL로 채운다.

## 오류

| HTTP·code | 상황 |
|---|---|
| 400 INVALID_REQUEST | 형식 오류, Idempotency-Key 누락·형식, 같은 시간으로 변경, period·page·size 오류 |
| 400 RESERVATION_SLOT_UNAVAILABLE | 휴무·점심·진료 시간 밖·칸 경계 아님·지난 시각·14일 밖 |
| 404 HOSPITAL_NOT_FOUND | 없거나 이용 정지된 병원 |
| 404 RESERVATION_NOT_FOUND | 없거나 본인/소속 병원의 예약이 아님(병원 상세·excludeReservationId 포함) |
| 409 SLOT_NOT_AVAILABLE | 같은 칸에 활성 예약이 있음 |
| 409 CONCURRENT_MODIFICATION | expectedVersion 불일치 |
| 409 INVALID_STATUS_TRANSITION | 확정이 아니거나 진료 시각이 지난 예약의 변경·취소 |
| 409 IDEMPOTENCY_KEY_REUSED | 같은 키로 다른 본문 |
| 409 RESERVATION_CONFLICT | 운영 일정 변경·임시 휴무가 확정 예약과 충돌 |

409 코드 세 개(`SLOT_NOT_AVAILABLE`, `CONCURRENT_MODIFICATION`, `INVALID_STATUS_TRANSITION`)는 draft에 이미 정의된 이름을 따른다.
