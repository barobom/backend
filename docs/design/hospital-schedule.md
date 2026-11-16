# 병원 운영 일정·임시 휴무

승인되고 소속이 확인된 ACTIVE 병원 담당자(HOSPITAL_ADMIN)가 소속 병원의 요일별 진료·점심·정기 휴무와 날짜 단위 임시 휴무를 관리한다. 병원 ID는 경로·본문으로 받지 않고 인증 단계에서 DB로 확인한 소속 병원 ID를 사용한다. 이 일정은 이후 환자 예약 가능 시간 계산의 기준이다.

## API

| 메서드·경로 | 역할 | 요청 | 성공 응답 |
|---|---|---|---|
| GET /api/v1/hospital/schedule | 요일별 일정 조회 | 없음 | 200, timezone·slotMinutes(30)·weekly 7개 |
| PUT /api/v1/hospital/schedule | 7개 요일 전체 교체 | `{ "weekly": [7개 요일] }` | 200, 변경 후 일정 |
| GET /api/v1/hospital/closures | 임시 휴무 기간 조회 | from·to 필수(yyyy-MM-dd, 양 끝 포함, 최대 366일) | 200, `{ items: [...] }` 날짜순 |
| POST /api/v1/hospital/closures | 임시 휴무 추가 | `{ "date": "2026-12-24", "reason": "선택, 100자 이하" }` | 201, id·date·reason·createdAt |
| DELETE /api/v1/hospital/closures/{closureId} | 임시 휴무 삭제 | 없음 | 204 |

weekly 항목은 가입 신청의 운영 일정과 같은 모양이다: `dayOfWeek`(월=1~일=7), `closed`, `openTime`, `closeTime`, `breakStart`, `breakEnd`(HH:mm, Asia/Seoul 벽시계 시각).

## 규칙

- 일정 변경은 월~일을 중복 없이 모두 보내야 하며 전체를 교체한다. 검증은 가입 신청과 같은 `WeeklyHoursValidator`를 사용한다: 휴무일은 모든 시각이 null, 진료일은 시작<종료, 점심시간은 둘 다 생략하거나 진료 시간 안의 시작<종료 구간이다.
- 예약 칸은 30분 고정이고 한 칸 정원은 1명이다. draft의 `slotMinutes`·`capacityPerSlot` 설정 입력과 여러 진료 구간 배열은 받지 않는다.
- 임시 휴무는 하루 단위다. 시간 단위 부분 휴무는 받지 않는다. 오늘(Asia/Seoul) 이후 날짜만 추가할 수 있고, 같은 병원의 같은 날짜가 이미 있으면 409 CLOSURE_ALREADY_EXISTS다. 사유는 앞뒤 공백을 제거하며 빈 사유는 null로 저장한다.
- 다른 병원의 휴무 ID로 삭제하면 존재 여부를 알리지 않고 404 CLOSURE_NOT_FOUND다. 목록에도 소속 병원의 휴무만 나온다.
- **이미 잡힌 예약은 자동 취소하지 않는다.** 아직 시작하지 않은 확정 예약이 바뀐 일정의 진료 시간·점심과 맞지 않거나, 임시 휴무로 지정하려는 날에 있으면 409 RESERVATION_CONFLICT로 거부하고 기존 예약과 일정은 그대로 둔다. 검사는 병원 행 잠금 직후 같은 트랜잭션에서 한다.

## 동시성

일정 교체·휴무 추가·휴무 삭제는 먼저 소속 병원 행을 `PESSIMISTIC_WRITE`로 잠근다. 같은 병원의 일정 쓰기와 이후 예약 쓰기가 같은 잠금으로 순서대로 처리되므로, 일정 변경 중 새 예약이 끼어드는 경쟁을 막는다. 같은 날짜의 동시 휴무 추가는 잠금 순서대로 한 건만 성공하며, `UNIQUE(hospital_id, closure_date)`가 마지막 방어선이다.

## 저장 (V6)

`hospital_closures`: id CHAR(36) PK, hospital_id FK→hospitals, closure_date DATE, reason VARCHAR(100) NULL(공백만은 금지), created_by FK→user_accounts, created_at TIMESTAMP(6) UTC. `UNIQUE(hospital_id, closure_date)`. 작성자 ID는 응답하지 않는다. 휴무 삭제는 행을 삭제하며 별도 이력은 남기지 않는다.

## 오류

| HTTP·code | 의미 |
|---|---|
| 400 INVALID_REQUEST | 요일 누락·중복, 시각 형식·순서, from·to 누락·역전·366일 초과, 지난 날짜, 사유 100자 초과, UUID 형식 |
| 401 UNAUTHORIZED | 인증 없음·만료 |
| 403 ACCESS_DENIED / HOSPITAL_APPROVAL_REQUIRED / HOSPITAL_SUSPENDED | 병원 담당자가 아님, 승인·소속 미확인, 정지된 병원 |
| 404 CLOSURE_NOT_FOUND | 없거나 다른 병원의 휴무 |
| 409 CLOSURE_ALREADY_EXISTS | 같은 날짜의 휴무가 이미 있음 |
| 409 RESERVATION_CONFLICT | 바뀐 일정·휴무 날짜와 맞지 않는 확정 예약이 있음 |
| 503 AUTHENTICATION_UNAVAILABLE | 인증 단계의 계정 상태 조회 장애 |

테스트는 임시 MySQL과 가상 계정으로 실제 가입·승인·로그인을 거쳐 실행하며 실행 로그·결과 JSON을 따로 저장하지 않는다.
