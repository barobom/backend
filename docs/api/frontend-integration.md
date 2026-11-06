# 프론트 연동 안내

Swagger UI는 `/swagger-ui/index.html`, 실행 가능한 API의 OpenAPI JSON은 `/v3/api-docs`다. 상단 문서 선택에서 **현재 실행 API**와 **업무 API 설계 초안 (미구현)**을 구분한다. 업무 초안의 서버는 의도적으로 실행 불가능한 `.invalid` 주소이며 실제 검색·예약·환자 관리 기능은 없다.

## 현재 호출 가능한 계약

| 메서드·경로 | 요청 | 성공 응답 | 주요 오류 |
|---|---|---|---|
| GET /api/v1/system/info | 인증 없음 | 200, service·version | 500 |
| POST /api/v1/auth/signup | email·password·name JSON | 201, id·email·name·role·hospitalId | 400 INVALID_REQUEST, 409 EMAIL_EXISTS |
| POST /api/v1/auth/login | email·password JSON | 200, accessToken·tokenType·expiresIn | 400 INVALID_REQUEST, 401 INVALID_CREDENTIALS |
| GET /api/v1/auth/me | Authorization: Bearer 헤더 | 200, 계정 정보 | 401 UNAUTHORIZED 또는 INVALID_TOKEN |
| GET /actuator/health/readiness | 인증 없음 | 200, status=UP | DB 장애 시 503 |

공개 가입 결과는 항상 PATIENT이며 hospitalId=null이다. role/hospitalId 입력으로 병원 권한을 얻을 수 없다. 병원 계정 승인 기능은 미구현이다. 이메일은 앞뒤 공백 제거와 소문자 정규화를 하고 비밀번호는 UTF-8 기준 8~72바이트다. BCrypt cost 12를 사용한다.

가입 응답 예시는 가상 값이다.

```json
{
  "id": "11111111-1111-4111-8111-111111111111",
  "email": "demo@example.invalid",
  "name": "가상 환자",
  "role": "PATIENT",
  "hospitalId": null
}
```

로그인 성공은 `{ "accessToken": "<응답으로 받은 토큰>", "tokenType": "Bearer", "expiresIn": 900 }` 형식이다. 비밀번호·토큰을 콘솔이나 분석 도구에 기록하지 않는다. access token은 900초 후 만료되며 refresh token·즉시 폐기 API는 없다. 만료되면 다시 로그인한다.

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
| 401 | UNAUTHORIZED, INVALID_CREDENTIALS, INVALID_TOKEN | 인증 입력 또는 재로그인 |
| 403 | ACCESS_DENIED | 역할·소속 병원 접근 거부 |
| 404 | NOT_FOUND | 경로 확인 |
| 405 | METHOD_NOT_ALLOWED | HTTP 메서드 확인 |
| 409 | EMAIL_EXISTS | 중복 이메일 안내 |
| 415 | UNSUPPORTED_MEDIA_TYPE | Content-Type: application/json 확인 |
| 500 | INTERNAL_ERROR | requestId를 전달하여 서버 로그 확인 |

CORS는 localhost:3000·localhost:5173을 명시적으로 허용한다. credentials/cookie 인증은 사용하지 않는다. 운영 프론트 주소가 정해지면 배포 설정의 CORS_ALLOWED_ORIGINS에 정확한 scheme·host·port를 추가한다. `*` 허용으로 대체하지 않는다. CORS는 브라우저 출처 정책이며 인증·권한 검사를 대신하지 않는다.

## 미구현 업무 계약의 협의 사항

`/contracts/mvp-openapi-draft.json`은 지도 병원 탐색, 예약/변경/취소, 병원 월간 예약 집계, 점심·정기 휴무·임시 휴무, 소속 환자 조회의 요청·응답 초안이다. 모든 operation에 PLANNED 표시가 있다. 응답 예시는 설계이며 실제 실행 결과가 아니다.

- 날짜·월은 Asia/Seoul 기준, 예약 시각은 시간대가 있는 ISO 8601이다.
- 예약자는 JWT sub, 병원 관리자 소속은 JWT hospital_id에서 결정하는 초안이다.
- 취소 이력은 보존하고 달력의 예약 건수에서 취소를 제외하며 취소 건수는 별도 집계하는 초안이다.
- 점심·휴무 시간의 신규 예약은 차단한다. 진료 일정 변경 시 기존 예약과 충돌하면 409로 거부하고 자동 취소하지 않는 정책을 제안한다.
- 예약 생성·변경·취소는 Idempotency-Key와 버전 충돌 처리, 트랜잭션 내 정원 재검사를 구현해야 한다. 아직 저장 구조나 업무 서비스는 없다.

위 정책은 프론트·팀 협의 전 초안이다. 회원가입/인증 기반 외 업무 기능은 이 단계에서 구현하지 않는다.
