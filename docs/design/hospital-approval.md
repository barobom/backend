# 관리자 병원 가입 승인

피그마 관리자 페이지의 가입 승인 화면에 필요한 상태별 건수·목록·상세·승인·반려·반려 취소를 제공한다. 모든 API는 공통 로그인한 SYSTEM_ADMIN만 호출한다. 병원·환자 목록과 이용 정지는 별도 관리 API를 사용하며 결과 이메일 발송은 하지 않는다.

## API와 화면 연결

모든 경로의 앞부분은 /api/v1/admin/hospital-applications다.

| 메서드·나머지 경로 | 목적 | 입력 | 성공 응답 |
|---|---|---|---|
| GET /summary | 탭·사이드바의 전체 건수 | 없음 | pendingCount·approvedCount·rejectedCount |
| GET | 상태별 신청 목록 | status 기본 PENDING, page 기본 0, size 기본 20 | items·page·size·totalElements·totalPages·hasNext |
| GET /{id} | 선택한 신청 상세 | 신청 UUID | 담당자·병원·일정·현재 심사 결과 |
| POST /{id}/approve | 가입 승인 | 본문 없음 | id·status·reviewedBy·reviewedAt·rejectionReason·approvedHospitalId |
| POST /{id}/reject | 가입 반려 | rejectionReason 1~500자 | 같은 심사 결과 필드 |
| POST /{id}/cancel-rejection | 반려 취소 후 승인 대기로 복원 | 가입 신청 UUID, 본문 없음 | id·status(PENDING) |

목록 상태는 PENDING·APPROVED·REJECTED 중 하나다. page는 0 이상, size는 1~50이다. 전체 건수는 선택한 상태 전체 기준이며 summary 건수는 페이지 크기와 관계없다. 최신 접수 시각 내림차순, 같은 시각이면 신청 ID 내림차순으로 정렬한다. 존재하는 페이지 범위를 벗어나면 빈 items를 반환한다.

목록 항목은 id·hospitalName·departmentCode·applicantName·submittedAt·status만 포함한다. 상세는 applicant의 id·name·email·maskedPhoneNumber와 신청 당시 hospital·operatingHours, submittedAt·reviewedAt·reviewedBy·rejectionReason·approvedHospitalId를 포함한다.

담당자 휴대전화는 010-****-0000 형식으로 마스킹한다. 미입력·지원 형식 밖의 기존 값은 null로 반환하고 원본은 수정하지 않는다. 비밀번호·동의 기록·원본 휴대전화는 관리자 응답에 포함하지 않는다. 상세의 업무용 이메일과 병원 대표 전화는 심사에 필요한 값으로 제공한다. 병원 정보와 요일별 일정 형식은 [가입 신청 문서](hospital-registration.md)를 재사용한다.

Swagger의 관리자 담당자 모델 이름은 `AdminHospitalApplicationApplicant`이며 `maskedPhoneNumber`를 사용한다. 병원 가입·본인 조회의 담당자 모델은 `HospitalApplicationApplicant`이며 기존처럼 `phoneNumber`를 사용한다. 두 이름은 문서에서 구조가 합쳐지지 않도록 구분한 것이며 실제 JSON의 `applicant` 키와 응답 필드는 바꾸지 않는다.

화면 진입 시 summary와 목록을 조회하고, 행 선택 시 상세를 조회한다. 심사 성공 후 세 영역을 다시 조회한다. 이미 심사됐다는 409를 받았을 때도 결과를 다시 읽고 안내하며 버튼 요청을 자동 재시도하지 않는다.

반려 상세에서 status=REJECTED일 때만 ‘반려 취소’ 버튼을 표시한다. 확인 후 `POST /{id}/cancel-rejection`을 본문 없이 호출한다. id는 가입 신청 UUID이며 hospitalId가 아니다. 성공하면 반려 목록·summary를 다시 읽고 선택한 상세를 닫거나 다시 조회한다. 해당 신청은 승인 대기 목록으로 이동하며 원래 신청일 기준으로 정렬된다. 409를 받으면 최신 상태를 읽고 안내하며 취소를 자동 재시도하지 않는다.

## 승인·반려 처리

승인은 한 트랜잭션 안에서 다음 순서로 실행한다.

1. 신청 행을 잠그고 PENDING인지 확인한다. 현재 검토자의 SYSTEM_ADMIN 역할도 DB에서 잠금으로 확인한다.
2. 신청자 계정을 잠그고 HOSPITAL_ADMIN이면서 소속 병원이 없는지 확인한다. 월~일 신청 일정 7행도 확인한다.
3. 같은 사업자등록번호의 병원이 없는지 확인하고 신청 정보를 복사해 실제 병원·운영 일정 7행을 만든다.
4. 담당자 소속을 연결하고 신청을 APPROVED로 바꾸며 서버의 검토자·시각을 기록한다.

중간 저장이나 마지막 심사 저장이 실패하면 병원·일정·계정 연결·심사 결과를 모두 롤백한다. 같은 신청의 승인·반려는 행 잠금으로 직렬화하므로 한 요청만 성공한다. 다른 신청에서 같은 사업자를 동시에 승인해도 hospitals의 UNIQUE 제약으로 한 곳만 생성한다. 이미 승인된 병원과 충돌한 신청은 PENDING으로 남으며 담당자 소속도 연결되지 않는다.

반려는 PENDING 신청과 검토자를 확인한 뒤 필수 사유와 서버 시각을 기록한다. 사유 앞뒤 공백을 제거하고 1~500자로 검증한다. 병원·실제 일정·계정 소속은 만들지 않는다. 신청자 역할·소속 문제로 승인할 수 없는 신청도 반려로 종료할 수 있다.

신청자 ID·검토자 ID·심사 시각·승인 병원 ID는 클라이언트가 결정하지 않는다. 승인 요청은 본문이 필요 없으며 반려 요청은 rejectionReason만 보낸다. 승인·반려 API는 PENDING에서만 호출할 수 있다. 반려된 신청을 다시 심사하려면 아래 반려 취소 API로 먼저 PENDING으로 돌린다.

## 반려 취소 처리

새 테이블이나 상태를 추가하지 않고 같은 신청을 `REJECTED → PENDING`으로 돌린다. 한 트랜잭션에서 다음 순서로 처리한다.

1. 관리자 권한을 확인하고 기존 신청 행 잠금으로 같은 신청의 심사·취소 요청을 순서대로 처리한다.
2. REJECTED인지 확인한다. 대기·승인 완료·이미 취소된 신청이면 409 APPLICATION_NOT_REJECTED다. 현재 DB의 관리자 역할도 다시 확인한다.
3. status를 PENDING으로 바꾸고 rejectionReason·reviewedBy·reviewedAt·approvedHospitalId를 함께 null로 초기화한다. PENDING일 때 이 값들이 모두 null이어야 하는 기존 DB 제약을 따른다.
4. 저장 후 신청 ID와 PENDING만 반환한다. 저장에 실패하면 반려 상태·사유·심사자·심사일 전체를 롤백한다.

신청 ID·최초 신청일·신청 당시 병원 정보·요일별 일정·동의 기록·담당자 계정은 유지한다. 취소만으로 실제 병원·운영 일정·소속을 만들지 않는다. 이후 기존 승인·반려 API로 다시 심사할 수 있다. 사업자 중복이나 신청자 소속 충돌은 승인 단계에서 기존 규칙대로 확인한다.

기존 반려 사유·처리자·처리일은 초기화되며 별도 취소·심사 이력은 보관하지 않는다. 취소한 관리자를 reviewedBy에 기록하면 PENDING의 DB 제약과 충돌하므로 넣지 않는다. 기존 담당자 토큰도 다음 요청부터 본인 신청 조회와 `/auth/me`에서 PENDING을 확인하며 실제 승인 전까지 병원 업무 권한은 부여하지 않는다.

반려 취소 응답의 Swagger 모델은 `HospitalRejectionCancellationResult`이며 id·status만 포함한다. 기존 승인·반려 응답 `ReviewResult`와 구분해 초기화된 심사 필드를 응답으로 혼동하지 않도록 한다.

승인 결과의 approvedHospitalId는 심사 때 생성된 병원의 기록이다. 현재 접근 가능한 소속은 병원 담당자의 /auth/me 또는 /hospital-applications/me에서 확인한다. 승인 대기 때 발급받은 토큰도 유효기간 안이면 다음 요청부터 승인 결과를 반영한다. 실제 병원 운영 정보를 나중에 바꿔도 신청 당시 정보·일정은 보존한다.

## 응답 예시

아래 값은 설명용 가상 정보다.

~~~json
{ "pendingCount": 3, "approvedCount": 4, "rejectedCount": 0 }
~~~

반려 요청:

~~~json
{ "rejectionReason": "신청한 병원 정보를 다시 확인해 주세요." }
~~~

반려 취소 응답:

~~~json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "status": "PENDING"
}
~~~

승인 응답:

~~~json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "status": "APPROVED",
  "reviewedBy": "22222222-2222-4222-8222-222222222222",
  "reviewedAt": "2026-11-13T00:00:00Z",
  "rejectionReason": null,
  "approvedHospitalId": "33333333-3333-4333-8333-333333333333"
}
~~~

시각은 UTC로 반환하고 프론트에서 한국 시간으로 표시한다. 주소는 기본·상세 문자열 그대로 사용하며 서버 좌표 변환이나 카카오 키는 추가하지 않는다. 승인하면 신청서의 위도·경도를 실제 병원으로 복사한다.

## 주요 오류

| HTTP·code | 의미 |
|---|---|
| 400 INVALID_REQUEST | 상태·페이지·UUID·반려 사유 오류 |
| 401 UNAUTHORIZED | 토큰 없음·만료·유효하지 않은 계정 |
| 403 ACCESS_DENIED | SYSTEM_ADMIN이 아니거나 검토자의 현재 역할이 취소됨 |
| 404 APPLICATION_NOT_FOUND | 지정한 신청이 없음 |
| 409 APPLICATION_ALREADY_REVIEWED | 다른 요청에서 이미 승인·반려됨 |
| 409 APPLICATION_NOT_REJECTED | 반려 취소 대상이 대기·승인 완료이거나 이미 취소됨 |
| 409 HOSPITAL_ALREADY_REGISTERED | 같은 사업자의 병원이 이미 있음 |
| 409 APPLICANT_STATE_CONFLICT | 승인할 담당자의 역할·소속이 신청 상태와 맞지 않음 |
| 409 APPLICATION_SCHEDULE_INCOMPLETE | 승인에 필요한 월~일 일정이 빠짐 |
| 500 INTERNAL_ERROR | 저장 중 예상하지 못한 실패. 심사 트랜잭션은 롤백 |
| 503 AUTHENTICATION_UNAVAILABLE | 인증 중 현재 계정 DB 조회 불가. 토큰 유지 후 재시도 |

## 초기 관리자와 검증 범위

초기 관리자 계정은 운영자가 별도 관리 절차로 준비한다. 공개 가입으로 SYSTEM_ADMIN을 만들거나 이메일 도메인만 보고 관리자 권한을 부여하지 않는다. 테스트에서는 가상 계정 역할만 임시 DB에서 준비하고, 병원 신청·로그인·승인·반려는 실제 API로 실행한다.

통합 테스트의 소속 확인 경로는 테스트 전용 컨트롤러이며 운영 API로 공개하지 않는다. 롤백 실험에서는 지정한 저장 호출 하나만 제어된 예외로 실패시키고 앞서 저장한 실제 MySQL 데이터를 확인한다. 반려 취소 롤백은 PENDING 변경을 실제 DB에 flush한 뒤 예외를 발생시켜 원래 반려 행 전체가 복구되는지 확인한다. 동시 심사·취소는 실제 트랜잭션·행 잠금·UNIQUE 제약을 사용한다. 별도 실행 로그·결과 JSON은 보관하지 않는다.
