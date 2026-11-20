# 관리자 회원 관리

[피그마 회원 관리 화면](https://www.figma.com/design/RVkHZNTcMeEtDdupAsOCa3?node-id=160-2158)의 환자 검색·목록·이용 정지·해제 기능이다. 공통 로그인한 SYSTEM_ADMIN만 사용하며 병원 담당자·관리자는 관리 대상에서 제외한다.

## API

| 메서드·경로 | 역할 | 요청 | 응답·기타사항 |
|---|---|---|---|
| GET /api/v1/admin/patients | 이름 또는 이메일로 환자 검색 | keyword 선택, page 기본 0, size 기본 20 | items·page·size·totalElements·totalPages·hasNext. ACTIVE·SUSPENDED 모두 조회 |
| PATCH /api/v1/admin/patients/{id}/status | 환자 이용 정지 또는 해제 | `{ "status": "SUSPENDED" }` 또는 `{ "status": "ACTIVE" }` | id·status·statusChangedBy·statusChangedAt. 서버 관리자·시각 기록 |

검색어는 앞뒤 공백을 제거하고 이름 또는 이메일에 포함되는 글자로 검색한다. 이메일은 가입 시 저장한 소문자와 비교하므로 대소문자 구분 없이 검색한다. 미입력·공백은 전체 환자이며 최대 254자다. `%`, `_`, `!`, 역슬래시도 글자 자체로 검색한다. 검색어는 로그나 분석 도구에 기록하지 않는다.

정렬은 가입 시각 내림차순·같은 시각은 ID 내림차순이다. totalElements는 검색 조건에 맞는 환자 전체 건수다. page는 0 이상, size는 1~50이고 DB에서 처리할 수 없는 큰 오프셋은 400이다. 범위를 벗어난 정상 페이지는 빈 items를 반환한다.

| 목록 필드 | 화면에서 하는 일 |
|---|---|
| id | 상태를 바꿀 환자 계정 ID |
| name | 환자 이름 |
| maskedEmail | 아이디 일부를 숨긴 이메일. 예: us***1@example.invalid |
| maskedPhoneNumber | 휴대전화 뒷자리만 표시. 예: 010-****-0000 |
| joinedAt | 서버 가입 시각. 프론트에서 Asia/Seoul 날짜로 표시 |
| reservationCount | 모든 병원의 취소 제외 예약 수. 예약이 없으면 0. 목록 환자 ID를 IN으로 묶은 집계 쿼리 한 번으로 구함 |
| status | ACTIVE는 ‘정상’, SUSPENDED는 ‘이용 정지’로 표시 |

원본 email·phoneNumber, 비밀번호·동의 기록은 목록에 포함하지 않는다. 이메일 아이디가 4글자 이상이면 앞 2글자·끝 1글자만 남긴다. 3글자는 앞·끝 1글자, 2글자는 앞 1글자, 1글자는 전부 숨긴다. 도메인은 표시한다. 지원하지 않는 기존 이메일·휴대전화와 미입력 휴대전화는 null로 반환하며 원본을 임의로 보완하지 않는다.

## 프론트 연결

1. 관리자 로그인 후 환자 목록을 조회하고 totalElements로 ‘전체 N명’을 표시한다. 검색어가 바뀌면 page=0으로 조회한다.
2. ACTIVE 행의 ‘정지’는 SUSPENDED, SUSPENDED 행의 ‘해제’는 ACTIVE를 PATCH한다.
3. 성공 후 현재 조건의 목록을 다시 읽는다. 같은 상태를 반복 요청하면 200과 원래 마지막 처리 기록을 반환한다.
4. 404면 목록을 다시 읽고, 401은 재로그인, 403은 현재 이용 상태·관리자 권한을 확인한다.

목표 상태를 지정하므로 재시도로 상태가 반전되지 않는다. 같은 환자의 동시 요청은 행 잠금을 얻은 순서대로 처리하고 마지막 실제 변경이 남는다. 오래된 화면의 버전을 비교해 충돌을 거부하는 기능은 아니다.

## 정지 환자의 로그인·접근

공통 로그인·환자 가입·내 정보 응답에 accountStatus를 추가한다. 신규·기존 계정은 ACTIVE이며 환자 정지 시 SUSPENDED다. 병원·관리자의 accountStatus는 ACTIVE로 유지한다. 병원 자체의 hospitalStatus와 별도 값이다.

정지 환자도 로그인·`GET /api/v1/auth/me`는 가능하다. 프론트는 role에 따른 페이지 이동 전에 accountStatus=SUSPENDED를 확인해 이용 정지 안내 화면으로 보낸다. 새 토큰을 받아도 서비스 접근은 차단한다. 내 정보는 본인 정보라 원래 연락처를 반환하며 관리자 목록의 마스킹과 구분한다.

요청마다 DB에서 현재 계정 상태를 읽는다. 정지 후 시작한 다음 인증 요청부터 기존 토큰도 `/api/v1/patient/**`와 그 외 비공개 경로에서 403 ACCOUNT_SUSPENDED를 받는다. 역할을 지정하지 않고 authenticated만 검사하는 새 경로로 우회하지 않도록 기본 비공개 경로도 ACTIVE를 확인한다. 공개 API·가입 안내·Swagger는 이용할 수 있으며 유효하지 않은 토큰은 기존 401이다. 이미 인증을 끝낸 진행 중 요청을 취소하지는 않는다.

해제 후 같은 토큰이 유효하면 다음 요청부터 다시 사용할 수 있다. 계정 ID·역할·전화번호·동의·가입일·비밀번호를 바꾸거나 계정을 삭제하지 않는다. 환자 경로와 일반 비공개 경로는 테스트에서 등록한 경로로 실제 인증 필터를 검증한다. 정지할 때 기존 예약을 자동 취소하지 않는다. 회원 목록의 예약 수는 [예약](reservation.md)의 reservationCount를 따른다.

## 저장과 오류

V5만 추가하고 이미 적용한 V1~V4는 수정하지 않는다. user_accounts에 status·status_changed_by·status_changed_at을 추가하며 신규 테이블은 없다. 기존 세 역할 계정은 ACTIVE로 보존하고 hospitals의 기존 정지 상태는 변경하지 않는다.

변경은 환자 행 잠금 → PATIENT 확인 → 현재 관리자 계정 잠금·역할 확인 → 상태·처리 기록 저장 순서다. 처리자·시각은 서버 값이며 저장 실패 시 함께 롤백한다. 같은 상태라면 처음의 null 기록도 유지한다. 전체 이력·정지 사유 입력 기능은 현재 화면 범위가 아니다. DB는 상태 값·처리 기록 쌍·처리자 FK를 검사하며 병원·관리자 계정에 환자 정지 상태나 기록이 생기지 못하게 제한한다.

| HTTP·code | 의미 |
|---|---|
| 400 INVALID_REQUEST | 검색·페이지·UUID·상태 입력 오류. 상태는 문자열 ACTIVE·SUSPENDED만 허용 |
| 401 UNAUTHORIZED | 인증 없음·만료·잘못된 토큰 |
| 403 ACCESS_DENIED | SYSTEM_ADMIN 권한 없음 |
| 403 ACCOUNT_SUSPENDED | 정지 환자의 서비스 접근. 정지 안내 화면 표시 |
| 404 PATIENT_NOT_FOUND | 대상이 없거나 환자 계정이 아님 |
| 500 INTERNAL_ERROR | 저장 등 내부 처리 실패. 상태·처리 기록 함께 롤백 |
| 503 AUTHENTICATION_UNAVAILABLE | 인증 중 현재 계정 상태 조회 장애. 토큰 유지 후 재시도 |

테스트는 임시 MySQL·가상 계정만 사용한다. 실제 사용자 정보를 준비하거나 실행 로그·결과 JSON을 별도 파일·저장소에 보관하지 않는다.
