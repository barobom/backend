# 프론트 연동 안내

Swagger UI는 `/swagger-ui/index.html`, 실행 가능한 API의 OpenAPI JSON은 `/v3/api-docs`다. 상단 문서 선택에서 **현재 실행 API**와 **업무 API 설계 초안 (미구현)**을 구분한다. 업무 초안의 서버는 의도적으로 실행 불가능한 `.invalid` 주소다. 초안 중 구현을 마친 operation은 IMPLEMENTED로 표시하며 환자용 지도 검색·병원 상세도 IMPLEMENTED다. 관리자 병원명 검색은 아래 현재 API로 제공한다.

Swagger 버튼·입력 검증 안내는 한글로 표시한다. API 경로·필드명·JSON 예시와 실제 요청·응답은 번역하지 않는다. UUID 입력란에는 숫자 순번이 아니라 조회 API가 반환한 실제 ID를 넣는다. ‘인증’에는 로그인 응답의 accessToken만 입력하며 Bearer 접두사는 자동으로 붙는다.

## 현재 호출 가능한 계약

| 메서드·경로 | 요청 | 성공 응답 | 주요 오류 |
|---|---|---|---|
| GET /api/v1/system/info | 인증 없음 | 200, service·version | 500 |
| GET /api/v1/departments | 인증 없음, 본문·페이지 조건 없음 | 200, 진료과 10개의 code·name 배열 | 500 |
| GET /api/v1/auth/signup-policy | 인증 없음 | 200, termsVersion·privacyVersion | 500 |
| POST /api/v1/auth/signup | email·password·name·phoneNumber·agreements JSON | 201, 계정 정보·phoneNumber·role·accountStatus·hospitalId·approvalStatus·hospitalStatus | 400 INVALID_REQUEST / AGREEMENT_VERSION_MISMATCH, 409 EMAIL_EXISTS |
| POST /api/v1/auth/login | email·password JSON | 200, accessToken·tokenType·expiresIn·role·accountStatus·approvalStatus·hospitalId·hospitalStatus | 400 INVALID_REQUEST, 401 INVALID_CREDENTIALS |
| GET /api/v1/auth/me | Authorization: Bearer 헤더 | 200, 현재 계정·권한·승인 정보 | 401 UNAUTHORIZED, 503 AUTHENTICATION_UNAVAILABLE |
| GET /api/v1/hospital-applications/policy | 인증 없음 | 200, 공통 두 동의·병원 정보 동의 버전 | 500 |
| POST /api/v1/hospital-applications | account·hospital(latitude·longitude 필수 포함)·hospitalInfoAgreement·operatingHours JSON | 201, 신청 정보·status=PENDING | 400 입력·버전 오류, 409 이메일·기등록 병원 충돌 |
| GET /api/v1/hospital-applications/me | Authorization: Bearer 헤더 | 200, 본인 신청·현재 상태·반려 사유 | 401 UNAUTHORIZED, 403 ACCESS_DENIED, 404 APPLICATION_NOT_FOUND, 503 AUTHENTICATION_UNAVAILABLE |
| GET /api/v1/admin/hospital-applications/summary | SYSTEM_ADMIN Bearer | 200, pendingCount·approvedCount·rejectedCount | 401·403·503 |
| GET /api/v1/admin/hospital-applications | SYSTEM_ADMIN, status·page·size | 200, items와 페이지 정보 | 400 INVALID_REQUEST, 401·403·503 |
| GET /api/v1/admin/hospital-applications/{id} | SYSTEM_ADMIN, 신청 ID | 200, 신청·병원·일정·담당자 정보 | 400·401·403·404·503 |
| POST /api/v1/admin/hospital-applications/{id}/approve | SYSTEM_ADMIN, 본문 없음 | 200, 심사 결과·approvedHospitalId | 400·401·403·404·409·503 |
| POST /api/v1/admin/hospital-applications/{id}/reject | SYSTEM_ADMIN, rejectionReason | 200, 반려 결과·사유 | 400·401·403·404·409·503 |
| GET /api/v1/admin/hospitals | SYSTEM_ADMIN, keyword·page·size | 200, 병원 목록·검색 전체 건수 | 400·401·403·503 |
| GET /api/v1/admin/hospitals/{id} | SYSTEM_ADMIN, 목록의 병원 ID | 200, 현재 병원·담당자·운영 일정·이용 상태·승인 연결 정보 | 400·401·403·404·503 |
| PATCH /api/v1/admin/hospitals/{id}/status | SYSTEM_ADMIN, status=ACTIVE 또는 SUSPENDED | 200, 현재 상태·마지막 처리자·시각 | 400·401·403·404·503 |
| GET /api/v1/admin/patients | SYSTEM_ADMIN, keyword·page·size | 200, 마스킹한 환자 목록·검색 전체 건수 | 400·401·403·503 |
| PATCH /api/v1/admin/patients/{id}/status | SYSTEM_ADMIN, status=ACTIVE 또는 SUSPENDED | 200, 현재 상태·마지막 처리자·시각 | 400·401·403·404·503 |
| GET /api/v1/hospital/schedule | 승인된 ACTIVE 병원 담당자 Bearer | 200, timezone·slotMinutes·weekly 7개 | 401·403·503 |
| PUT /api/v1/hospital/schedule | 병원 담당자, weekly 7개 요일 JSON | 200, 변경 후 일정 | 400 INVALID_REQUEST, 401·403·503 |
| GET /api/v1/hospital/closures | 병원 담당자, from·to(yyyy-MM-dd) | 200, items(id·date·reason·createdAt) | 400·401·403·503 |
| POST /api/v1/hospital/closures | 병원 담당자, date·reason JSON | 201, 추가된 임시 휴무 | 400, 409 CLOSURE_ALREADY_EXISTS, 401·403·503 |
| DELETE /api/v1/hospital/closures/{closureId} | 병원 담당자, 휴무 ID | 204 | 400, 404 CLOSURE_NOT_FOUND, 401·403·503 |
| GET /api/v1/hospitals | ACTIVE 환자 Bearer, south·north·west·east 필수, departmentCode·keyword·centerLat·centerLng·cursor·limit 선택 | 200, items(거리·도보 분·isOpenNow·earliestAvailableAt)·pageInfo(nextCursor·hasNext) | 400 INVALID_REQUEST, 401·403·503 |
| GET /api/v1/hospitals/{hospitalId} | ACTIVE 환자 Bearer, centerLat·centerLng 선택 | 200, 기본 정보·weekly 7개·isOpenNow·earliestAvailableAt | 400, 404 HOSPITAL_NOT_FOUND, 401·403·503 |
| GET /api/v1/hospitals/{hospitalId}/availability | ACTIVE 환자 Bearer, date(yyyy-MM-dd) | 200, closed·slots(startsAt·endsAt·bookable·reason) | 400, 404 HOSPITAL_NOT_FOUND, 401·403·503 |
| POST /api/v1/patient/reservations | 환자, Idempotency-Key 헤더, hospitalId·startsAt·symptom JSON | 201, 예약 상세 | 400 RESERVATION_SLOT_UNAVAILABLE, 404, 409 SLOT_NOT_AVAILABLE·IDEMPOTENCY_KEY_REUSED |
| GET /api/v1/patient/reservations | 환자, period(UPCOMING·PAST)·page·size | 200, items와 페이지 정보 | 400·401·403·503 |
| GET /api/v1/patient/reservations/{id} | 환자, 예약 ID | 200, 예약 상세(증상·직전 일정) | 400, 404 RESERVATION_NOT_FOUND |
| PATCH /api/v1/patient/reservations/{id}/schedule | 환자, startsAt·expectedVersion | 200, 변경된 예약 | 400, 404, 409 SLOT_NOT_AVAILABLE·CONCURRENT_MODIFICATION·INVALID_STATUS_TRANSITION |
| POST /api/v1/patient/reservations/{id}/cancel | 환자, expectedVersion·reason | 200, 취소된 예약 | 400, 404, 409 CONCURRENT_MODIFICATION·INVALID_STATUS_TRANSITION |
| GET /api/v1/hospital/reservations | 병원 담당자, date·status(선택) | 200, summary(total·rescheduled·cancelled)·items | 400·401·403·503 |
| PATCH /api/v1/hospital/reservations/{id}/schedule | 병원 담당자, startsAt·expectedVersion | 200, 변경된 병원 예약 | 400 INVALID_REQUEST·RESERVATION_SLOT_UNAVAILABLE, 404, 409 SLOT_NOT_AVAILABLE·CONCURRENT_MODIFICATION·INVALID_STATUS_TRANSITION |
| POST /api/v1/hospital/reservations/{id}/cancel | 병원 담당자, expectedVersion·reason(선택) | 200, 취소된 병원 예약(cancelReason 포함) | 400, 404, 409 CONCURRENT_MODIFICATION·INVALID_STATUS_TRANSITION |
| PATCH /api/v1/hospital/reservations/{id}/status | 병원 담당자, status·expectedVersion·memo(완료 시 필수) | 200, 변경된 예약 | 400, 404 RESERVATION_NOT_FOUND, 409 INVALID_STATUS_TRANSITION·CONCURRENT_MODIFICATION |
| GET /api/v1/hospital/calendar | 병원 담당자, month(YYYY-MM) | 200, 월 전체 날짜의 reservationCount·cancelledCount·closed | 400·401·403·503 |
| GET /api/v1/hospital/patients | 병원 담당자, keyword·page·size | 200, 이 병원 환자 목록(마스킹 연락처·예약 수·최근 예약·초진) | 400·401·403·503 |
| GET /api/v1/hospital/patients/{patientId}/reservations | 병원 담당자, page·size | 200, patient와 이 병원 이력(메모 포함) | 400, 404 PATIENT_NOT_FOUND |
| GET /actuator/health/readiness | 인증 없음 | 200, status=UP | DB 장애 시 503 |

환자 가입은 PATIENT를, 별도 병원 가입 신청은 HOSPITAL_ADMIN 계정을 만든다. 병원은 PENDING, hospitalId=null로 시작하므로 병원 관리 권한은 없다. role/hospitalId/status 입력으로 권한·승인 상태를 바꿀 수 없으며 SYSTEM_ADMIN의 심사 API로만 승인한다. 이메일은 앞뒤 공백 제거와 소문자 정규화를 하고 비밀번호는 UTF-8 기준 8~72바이트다. BCrypt cost 12를 사용한다.

## 환자 가입 요청과 응답

먼저 `/api/v1/auth/signup-policy`로 동의 버전을 조회한다. 현재 개발용 응답은 `{ "termsVersion": "v1", "privacyVersion": "v1" }`이다. 같은 버전의 안내를 프론트에서 표시하고 사용자가 두 항목에 동의하면 아래처럼 가입을 요청한다. 본문 문구와 버전은 팀에서 함께 관리한다.

아래는 실제 개인정보가 아닌 설명용 요청이다.

```json
{
  "email": "demo@example.invalid",
  "password": "<입력한 비밀번호>",
  "name": "가상 환자",
  "phoneNumber": "010-0000-0000",
  "agreements": {
    "termsAgreed": true,
    "termsVersion": "v1",
    "privacyAgreed": true,
    "privacyVersion": "v1"
  }
}
```

전화번호는 `010`으로 시작하는 숫자 11자리 또는 위 하이픈 형식만 받으며 앞뒤 공백을 제거한 뒤 숫자만 저장한다. 내부 공백·국가번호 형식은 지원하지 않는다. SMS·이메일 인증은 하지 않고 전화번호 중복도 허용한다. 두 동의는 필수이며 버전·동의 시각을 제외한 기본 회원 정보만 응답한다. 동의 시각은 서버가 기록하므로 요청에 보내지 않는다.

가입 응답 예시도 가상 값이다.

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "email": "demo@example.invalid",
  "name": "가상 환자",
  "phoneNumber": "01000000000",
  "role": "PATIENT",
  "accountStatus": "ACTIVE",
  "hospitalId": null,
  "approvalStatus": null,
  "hospitalStatus": null
}
```

가입 완료 후에는 별도로 로그인한다. 로그인 응답은 토큰 정보와 `role`, `accountStatus`, `approvalStatus`, `hospitalId`, `hospitalStatus`를 포함한다. 회원별 화면 이동과 접근 기준은 [공통 로그인 설명](../design/authentication.md)을 따른다. 비밀번호·토큰을 콘솔이나 분석 도구에 기록하지 않는다. access token은 900초 후 만료되며 refresh token·개별 토큰 폐기 API는 없다. 만료되면 다시 로그인한다.

기존 회원의 전화번호·동의 정보가 비어 있어도 로그인은 가능하다. 이름·이메일·비밀번호만 보내던 기존 가입 요청은 이제 400이므로 프론트는 전화번호와 `agreements`를 반드시 추가해야 한다.

## 병원 가입 신청

피그마의 담당자·병원 정보 화면과 운영 일정 화면을 클라이언트에서 이어서 입력받고, 마지막 신청 버튼에서 한 번에 제출한다. 중간 화면에서는 서버 계정이나 임시 비밀번호 기록을 만들지 않는다. 요청 전체 예시와 입력 규칙은 [병원 가입 신청 안내](../design/hospital-registration.md)를 따른다.

`/api/v1/hospital-applications/policy`의 세 버전과 실제 안내를 확인하고 공통 두 동의·병원 정보 동의를 제출한다. 공통 동의를 체크박스 하나로 표시한다면 이용약관·개인정보 안내를 모두 표시한 뒤 두 값을 함께 전달한다. 비밀번호 확인은 프론트에서 비교하며 요청에 별도 필드로 보내지 않는다.

병원 주소를 카카오 주소 검색으로 고르면 같은 결과의 `y`를 `hospital.latitude`, `x`를 `hospital.longitude`에 숫자로 넣어 보낸다. 카카오는 문자열로 주므로 숫자로 바꾼다. 좌표가 없거나 범위를 벗어나면 400 INVALID_REQUEST다.

진료과 선택 목록은 로그인 없이 `GET /api/v1/departments`로 조회한다. 요청 본문과 검색·페이지 조건은 없고 `code`·`name` 두 필드의 배열을 enum 선언 순서대로 반환한다. Swagger의 `department-controller` → ‘진료과 목록 조회’에서 확인할 수 있다.

```json
[
  { "code": "INTERNAL_MEDICINE", "name": "내과" },
  { "code": "PEDIATRICS", "name": "소아청소년과" },
  { "code": "ENT", "name": "이비인후과" },
  { "code": "DERMATOLOGY", "name": "피부과" },
  { "code": "ORTHOPEDICS", "name": "정형외과" },
  { "code": "FAMILY_MEDICINE", "name": "가정의학과" },
  { "code": "OPHTHALMOLOGY", "name": "안과" },
  { "code": "DENTISTRY", "name": "치과" },
  { "code": "NEUROLOGY", "name": "신경과" },
  { "code": "UROLOGY", "name": "비뇨의학과" }
]
```

`name`은 화면에 표시하고 선택한 `code` 문자열을 가입 요청의 `hospital.departmentCode`에 보낸다. 목록 조회와 가입 검증은 같은 `DepartmentCode` enum을 사용하므로 프론트에 진료과 목록을 따로 고정하지 않아도 된다. 이 조회는 DB를 읽거나 변경하지 않는다.

새 가입의 Swagger 모델 `HospitalSignupInput`에서도 [허용된 10개 코드](../design/hospital-registration.md#가입-시-허용하는-진료과)를 확인할 수 있다. 목록 밖 코드·소문자·숫자·누락은 400 INVALID_REQUEST다. 기존 조회 응답 `HospitalInput`은 예전 진료과 코드가 저장돼 있으면 원래 문자열을 반환한다.

신청 성공 후 공통 로그인으로 받은 `role=HOSPITAL_ADMIN`, `approvalStatus=PENDING`을 보고 승인 대기 화면으로 이동한다. 승인 대기·반려 상태에도 `/api/v1/hospital-applications/me`는 가능하지만 `/api/v1/hospital/**`는 403이다. 본인 조회에 신청 ID나 계정 ID를 보내지 않는다. 반려 후 수정·재신청, 승인 결과 메일 발송은 이번 범위가 아니다.

## 관리자 가입 승인 화면

공통 로그인 결과가 SYSTEM_ADMIN인 경우만 관리자 화면으로 이동한다. 상단 탭과 사이드바 배지는 summary의 상태별 전체 건수로 표시한다. 목록에서 신청을 선택하면 상세를 조회하고, 승인·반려 성공 후 summary·목록·상세를 다시 읽는다. 이미 처리됐다는 409도 현재 결과를 다시 조회해 안내하며 같은 심사를 자동으로 반복하지 않는다.

반려 상세에는 status=REJECTED일 때 ‘반려 취소’를 표시한다. 확인 후 `POST /api/v1/admin/hospital-applications/{id}/cancel-rejection`을 본문 없이 호출한다. id는 가입 신청 UUID이며 성공 응답은 id·status=PENDING이다. 반려 목록·summary와 선택 상세를 갱신하면 같은 신청이 원래 신청일 기준의 승인 대기 목록으로 이동한다. 기존 반려 사유·처리자·처리일은 초기화되고 별도 이력은 보관하지 않는다. 409 APPLICATION_NOT_REJECTED는 이미 상태가 바뀐 경우이므로 최신 데이터를 다시 읽는다. 본인 신청·`/auth/me`도 다음 요청부터 PENDING이며 실제 승인 전까지 병원 업무는 사용할 수 없다.

담당자 이메일은 상세에서만 제공하고 휴대전화는 maskedPhoneNumber를 그대로 표시한다. 관리자 요청·응답 전체를 콘솔이나 분석 도구에 기록하지 않는다. 자세한 필드와 요청 예시는 [관리자 병원 승인 안내](../design/hospital-approval.md)를 따른다.

## 관리자 병원 관리 화면

SYSTEM_ADMIN만 `/api/v1/admin/hospitals`를 호출한다. 검색어가 바뀌면 page=0으로 조회하고 totalElements로 ‘전체 N곳’을 표시한다. status=ACTIVE 행은 ‘정지’, SUSPENDED 행은 ‘해제’를 표시하고 PATCH로 목표 상태를 전달한 뒤 목록을 다시 읽는다. ‘오늘 예약’은 todayReservationCount(Asia/Seoul 오늘, 취소 제외, 없으면 0)를 그대로 표시한다.

병원 행을 선택하면 목록의 id로 `GET /api/v1/admin/hospitals/{id}`를 호출한다. 가입 신청 ID를 보내지 않는다. hospital로 병원 정보, manager로 담당자 정보, operatingHours로 요일별 진료·점심·정기 휴무, status로 현재 이용 상태를 표시한다. 병원과 운영 일정은 가입 당시 사본이 아닌 현재 값이다. 담당자 전화는 maskedPhoneNumber를 그대로 표시하며 대표 전화는 hospital.phoneNumber다. manager·signupApplication은 null일 수 있고 운영 일정이 없는 기존 병원은 operatingHours=[]이므로 빈 상태를 처리한다. 정지·해제 후에는 선택한 상세도 다시 조회한다.

로그인·내 정보의 hospitalStatus=SUSPENDED면 병원 이용 정지 안내 화면으로 이동한다. 승인 상태와 소속 ID가 있어도 병원 관리 화면으로 보내지 않는다. 정지 중 로그인·내 정보·본인 신청 조회는 유지된다. 상세 계약과 반복·동시 요청 규칙은 [관리자 병원 관리 안내](../design/hospital-management.md)를 따른다.

## 관리자 회원 관리 화면

SYSTEM_ADMIN만 `/api/v1/admin/patients`에서 환자를 이름 또는 이메일로 검색한다. 검색어가 바뀌면 page=0으로 조회하고 totalElements로 ‘전체 N명’을 표시한다. maskedEmail·maskedPhoneNumber를 그대로 표시하고 원본 연락처를 추정해 채우지 않는다. joinedAt은 한국 날짜로 변환한다. reservationCount는 모든 병원의 취소 제외 예약 수이며 예약이 없으면 0이다.

정지·해제는 환자 계정 ID와 목표 status를 PATCH한 뒤 목록을 다시 읽는다. 병원·관리자 ID는 404 PATIENT_NOT_FOUND이며 변경되지 않는다. 로그인·내 정보에서 accountStatus=SUSPENDED면 회원별 화면 이동 전에 이용 정지 안내 화면을 표시한다. 로그인·내 정보는 유지되지만 업무 호출은 403 ACCOUNT_SUSPENDED다. 상세 계약은 [관리자 회원 관리 안내](../design/patient-management.md)를 따른다.

## React에서 호출하는 예시

아래는 연동 설명용 코드이며 프론트 앱 구현은 아니다. `baseUrl`은 배포한 HTTPS 서버 주소로, `credentials`는 입력 폼 값으로 전달한다. 토큰은 예시 함수의 메모리 변수에만 보관한다.

```ts
let accessToken: string | undefined;

async function api(baseUrl: string, path: string, init: RequestInit = {}) {
  const headers = new Headers(init.headers);
  if (init.body) headers.set("Content-Type", "application/json");
  if (accessToken) headers.set("Authorization", `Bearer ${accessToken}`);
  const response = await fetch(`${baseUrl}${path}`, { ...init, headers });
  const body = await response.json();
  if (!response.ok) {
    if (response.status === 401) accessToken = undefined;
    throw { status: response.status, code: body.code,
      message: body.message, requestId: body.requestId };
  }
  return body;
}

async function login(baseUrl: string, credentials: { email: string; password: string }) {
  accessToken = undefined;
  const result = await api(baseUrl, "/api/v1/auth/login", {
    method: "POST", body: JSON.stringify(credentials)
  });
  accessToken = result.accessToken;
  return api(baseUrl, "/api/v1/auth/me");
}
```

## 오류·인증·CORS

공통 오류는 `{code, message, requestId}`다. 응답 헤더의 X-Request-ID로 동일 요청을 추적할 수 있다. 유효한 8~64자 영문·숫자·`_`·`-` 요청 ID를 보내면 사용하고, 그 외에는 서버가 새 UUID를 생성한다. 오류 응답에는 SQL·스택·입력 비밀번호를 포함하지 않는다.

| HTTP | code | 프론트 처리 |
|---|---|---|
| 400 | INVALID_REQUEST | 입력 형식 확인 |
| 400 | AGREEMENT_VERSION_MISMATCH | 현재 버전 조회 후 안내를 다시 보여주고 사용자에게 다시 동의받기 |
| 401 | UNAUTHORIZED, INVALID_CREDENTIALS, INVALID_TOKEN | 인증 입력 또는 재로그인 |
| 403 | ACCESS_DENIED | 역할·소속 병원 접근 거부 |
| 403 | HOSPITAL_APPROVAL_REQUIRED | 병원 승인·소속 정보 확인 안내 |
| 403 | ACCOUNT_SUSPENDED | 환자 이용 정지 안내 화면으로 이동 |
| 404 | PATIENT_NOT_FOUND | 환자 목록 다시 조회 |
| 403 | HOSPITAL_SUSPENDED | 병원 이용 정지 안내 화면으로 이동 |
| 404 | HOSPITAL_NOT_FOUND | 실제 병원 목록 다시 조회 |
| 404 | NOT_FOUND | 경로 확인 |
| 404 | APPLICATION_NOT_FOUND | 병원 계정의 가입 신청 확인 안내 |
| 404 | CLOSURE_NOT_FOUND | 임시 휴무 목록 다시 조회 |
| 409 | CLOSURE_ALREADY_EXISTS | 같은 날짜의 임시 휴무가 이미 있음을 안내하고 목록 다시 조회 |
| 400 | RESERVATION_SLOT_UNAVAILABLE | 예약 가능 시간을 다시 조회해 다른 칸 선택 |
| 404 | RESERVATION_NOT_FOUND | 내 예약 목록 다시 조회 |
| 409 | SLOT_NOT_AVAILABLE | 방금 다른 사람이 예약함. 가능 시간 다시 조회 |
| 409 | CONCURRENT_MODIFICATION | 예약 상세를 다시 읽고 최신 version으로 재시도 |
| 409 | INVALID_STATUS_TRANSITION | 이미 지났거나 확정이 아닌 예약. 상세 다시 조회 |
| 409 | IDEMPOTENCY_KEY_REUSED | 새 예약이면 새 Idempotency-Key 사용 |
| 409 | RESERVATION_CONFLICT | 병원 일정 변경이 기존 확정 예약과 충돌. 예약 먼저 조정 |
| 405 | METHOD_NOT_ALLOWED | HTTP 메서드 확인 |
| 409 | EMAIL_EXISTS | 중복 이메일 안내 |
| 409 | HOSPITAL_ALREADY_REGISTERED | 이미 승인된 병원인지 확인 안내 |
| 409 | APPLICATION_ALREADY_REVIEWED | 현재 심사 결과와 목록·건수를 다시 조회 |
| 409 | APPLICANT_STATE_CONFLICT | 신청자 계정 상태 확인 안내 |
| 409 | APPLICATION_SCHEDULE_INCOMPLETE | 신청 운영 일정 확인 안내 |
| 415 | UNSUPPORTED_MEDIA_TYPE | Content-Type: application/json 확인 |
| 500 | INTERNAL_ERROR | requestId를 전달하여 서버 로그 확인 |
| 503 | AUTHENTICATION_UNAVAILABLE | 서버의 계정 상태 조회 장애. 토큰을 삭제하지 않고 잠시 후 재시도 안내 |

CORS는 localhost:3000·localhost:5173을 명시적으로 허용한다. credentials/cookie 인증은 사용하지 않는다. 운영 프론트 주소가 정해지면 배포 설정의 CORS_ALLOWED_ORIGINS에 정확한 scheme·host·port를 추가한다. `*` 허용으로 대체하지 않는다. CORS는 브라우저 출처 정책이며 인증·권한 검사를 대신하지 않는다.

## 업무 API 설계 초안의 협의 사항

`/contracts/mvp-openapi-draft.json`은 지도 병원 탐색, 예약/변경/취소, 병원 월간 예약 집계, 점심·정기 휴무·임시 휴무, 소속 환자 조회의 요청·응답 초안이다. 아직 구현하지 않은 operation은 `x-implementation-status: PLANNED`, 구현을 마친 operation은 `IMPLEMENTED`로 표시한다. IMPLEMENTED operation의 실제 계약은 `/v3/api-docs`가 기준이다. 응답 예시는 설계이며 실제 실행 결과가 아니다.

## 병원 운영 일정·임시 휴무 화면

승인된 ACTIVE 병원 담당자만 사용한다. 화면 진입 시 `GET /api/v1/hospital/schedule`로 월~일 일정을 읽고, 저장 버튼은 7개 요일 전체를 `PUT`으로 보낸다. 일부 요일만 보내면 400이다. 임시 휴무 달력은 보이는 기간을 from·to로 조회하고, 날짜를 선택해 추가·삭제한 뒤 목록을 다시 읽는다. 지난 날짜는 추가할 수 없다. 일정 변경·휴무 추가는 기존 예약을 자동 취소하지 않으며, 기존 확정 예약과 충돌하면 409 RESERVATION_CONFLICT를 반환한다. 자세한 규칙은 [병원 운영 일정·임시 휴무](../design/hospital-schedule.md)를 따른다.

- 날짜·월은 Asia/Seoul 기준, 예약 시각은 시간대가 있는 ISO 8601이다.
- 예약자는 인증된 현재 계정 ID로 결정하고, 병원 소속은 DB에서 승인·소속을 확인한 값을 사용한다. 토큰의 과거 hospital_id만 신뢰하지 않는다.
- 취소 이력은 보존하고 달력의 예약 건수에서 취소를 제외하며 취소 건수는 별도 집계하는 초안이다.
- 점심·휴무 시간의 신규 예약은 차단한다. 진료 일정 변경 시 기존 예약과 충돌하면 409로 거부하고 자동 취소하지 않는 정책을 제안한다.
- 예약 생성·변경·취소는 Idempotency-Key와 버전 충돌 처리, 트랜잭션 내 정원 재검사로 구현했다.

## 환자 병원 찾기·상세 화면

지도가 움직이면 보이는 영역의 남·북 위도와 서·동 경도를 south·north·west·east로 보낸다. 내 위치(또는 지도 중심)를 centerLat·centerLng로 함께 보내면 가까운 순으로 정렬되고 distanceMeters·walkMinutes(67m/분, 올림)가 채워진다. 두 값은 함께 보내야 하며, 없으면 이름순이고 거리는 null이다. 진료과 칩은 departmentCode(GET /api/v1/departments의 code), 검색창은 keyword(병원명 부분 검색, 최대 100자)로 보낸다. 이용 중이고 좌표가 있는 병원만 나온다.

limit은 기본 20·최대 100이다. pageInfo.hasNext가 true면 nextCursor를 cursor로 그대로 보내 다음 페이지를 읽고, 지도 범위나 조건이 바뀌면 cursor 없이 처음부터 읽는다. isOpenNow는 Asia/Seoul 현재 시각 기준 진료 중(점심·정기 휴무·임시 휴무 제외) 여부, earliestAvailableAt은 오늘부터 14일 안의 가장 빠른 예약 가능 칸(+09:00)이며 없으면 null이다.

목록에서 병원을 고르면 상세를 읽는다. 상세는 주소·전화·좌표와 요일별 운영 일정 weekly(월=1~일=7, 운영 일정 화면과 같은 HH:mm 형식)를 준다. 이용 정지되거나 없는 병원은 404 HOSPITAL_NOT_FOUND이므로 목록을 다시 읽는다. 병원 담당자·관리자 계정은 이 경로를 호출할 수 없다(403).

## 환자 예약 화면

병원 상세에서 날짜를 고르면 `availability`로 칸을 읽고 `bookable=true`인 칸만 선택하게 한다. 예약 버튼을 누를 때 새 `Idempotency-Key`(예: `crypto.randomUUID()`)를 만들고, 네트워크 재시도에는 같은 키를 다시 쓴다. 409 SLOT_NOT_AVAILABLE이면 가능 시간을 다시 읽는다. 목록·상세의 cancelledBy가 HOSPITAL이면 “병원에서 취소한 예약”으로 표시하고 cancelReason을 함께 보여 준다. 일정 변경·취소는 상세의 `version`을 `expectedVersion`으로 보내고, 409 CONCURRENT_MODIFICATION이면 상세를 다시 읽는다. 시각은 `+09:00` ISO 8601이다. 자세한 규칙은 [예약](../design/reservation.md)을 따른다.

## 병원 예약 상세·일정 변경 화면

예약을 누르면 `GET /api/v1/hospital/reservations/{reservationId}`로 상세를 읽는다. 하루 목록 항목과 같은 `HospitalReservation`이며 증상·isFirstVisit·마스킹 연락처·진료 메모와 memoWrittenAt(+09:00)·직전 일정·cancelledBy·cancelReason·version을 준다. 시각은 다른 병원 API처럼 date + startTime(HH:mm)이다. 예약 경로(앱 예약·본인 방문)는 응답에 없으므로 고정 문구로 표시한다.

일정 변경 화면에서 날짜를 고르면 `GET /api/v1/hospital/availability?date=&excludeReservationId={변경할 예약 ID}`로 칸을 읽는다. 환자용 가능 시간과 같은 응답이며 변경할 예약의 현재 칸은 빈 칸으로 나온다. `bookable=true`인 칸만 고르게 하고, 저장 전까지 기존 예약은 유지된다. 다른 병원 예약 ID면 404다.

## 병원 예약 상세의 일정 변경·취소

소속 병원의 예약 ID로 위 병원 전용 API를 호출한다. 진료 시작 전 CONFIRMED만 새로 변경·취소하며, 다른 병원의 예약은 404다. 일정 변경은 startsAt·expectedVersion, 취소는 expectedVersion·선택 reason(최대 200자)을 JSON으로 보낸다. 환자와 같은 14일·30분·진료 시간·점심·휴무·중복 규칙을 적용하며 병원·환자·처리자 ID는 본문에 넣지 않는다.

성공 응답은 `HospitalReservation`이며 date·startTime/endTime(HH:mm)·직전 일정·마스킹 연락처·status·cancelReason·최신 version을 사용한다. cancelReason은 기존 병원 목록·상태 변경 응답에도 추가된 nullable 필드다. cancelledBy(PATIENT·HOSPITAL·null)로 환자 취소와 병원 취소를 구분해 환자 이력에 “환자 취소/병원 취소”로 표시한다. 환자용 ISO 시각 응답과 구분한다. 성공 후 기존/새 날짜의 목록·달력과 선택 예약을 갱신한다. 이미 취소된 예약은 같은 취소 요청에 기존 기록 그대로 200이며, 오래된 화면의 새 변경은 409 CONCURRENT_MODIFICATION이므로 다시 조회한다. 자세한 예외·동시 처리 규칙은 [예약 안내](../design/reservation.md)를 따른다.

현재 구현 범위는 회원가입·병원 가입 신청·관리자 승인·병원·환자 이용 정지 및 해제·관리자 회원 관리·인증·병원 운영 일정과 임시 휴무·환자 예약이다. 병원 쪽 예약 관리(하루 목록·상세·예약 가능 시간·일정 변경·취소·상태 변경·월간 달력)와 관리자 병원 목록의 오늘 예약 수도 구현했다. 병원 가입 승인·반려 결과 메일 발송은 구현하지 않았다. 소속 환자 목록·이력과 환자용 병원 지도 탐색·병원 상세도 구현했다.
