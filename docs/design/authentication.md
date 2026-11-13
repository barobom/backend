# 공통 로그인과 회원별 접근

환자·병원·플랫폼 관리자는 모두 `POST /api/v1/auth/login`에 이메일과 비밀번호를 보내 로그인한다. 환자 가입 API는 PATIENT를 만들고 병원 가입 신청 API는 소속 병원이 없는 HOSPITAL_ADMIN을 만든다. SYSTEM_ADMIN만 관리자 병원 신청 API에서 승인·반려할 수 있다.

## 환자 회원가입

1. `GET /api/v1/auth/signup-policy`로 현재 이용약관·개인정보 안내 버전을 조회한다. 로그인은 필요 없다.
2. 프론트에서 해당 버전의 안내 본문을 보여주고 사용자의 두 필수 동의를 받는다.
3. 이름·이메일·전화번호·비밀번호와 `agreements`를 `POST /api/v1/auth/signup`으로 보낸다.
4. 서버는 입력과 동의 버전을 검증하고 연락처·동의 기록을 가진 환자 계정을 저장한다. 가입 완료 응답은 201이며 로그인은 별도로 한다.

필수 동의에는 `termsAgreed=true`, `termsVersion`, `privacyAgreed=true`, `privacyVersion`이 모두 필요하다. 현재 개발용 버전은 각각 `v1`이다. 본문을 변경할 때는 프론트 안내와 `SignupPolicyService`의 버전을 함께 갱신한다. 본문 관리 기능은 이번 범위가 아니다.

휴대전화는 `01000000000` 또는 `010-0000-0000`을 허용하고 숫자 11자리로 저장한다. 전화번호의 앞뒤 공백은 제거하며 내부 공백·국가번호·다른 접두 번호는 받지 않는다. 전화번호 중복은 허용하고 본인 인증 수단으로 사용하지 않는다. 이름·이메일의 앞뒤 공백도 제거하며 비밀번호는 변경하지 않는다.

필수 입력·동의 누락, 동의 거부, 잘못된 형식은 400 INVALID_REQUEST다. 현재와 다른 동의 버전은 400 AGREEMENT_VERSION_MISMATCH다. 버전이 바뀌면 프론트는 현재 안내를 다시 보여주고 사용자에게 다시 동의를 받아야 한다. 중복 이메일은 기존과 같이 409 EMAIL_EXISTS다.

동의 시각은 클라이언트 입력을 사용하지 않고 서버에서 두 동의에 같은 시각으로 기록한다. 동의 버전·시각과 비밀번호 해시는 가입 응답에 포함하지 않는다. 기존 계정의 빈 연락처·동의 정보를 임의로 채우거나, 로그인할 때 새 동의를 기록하지 않는다. DB 마이그레이션은 추가하지 않고 앞 단계의 계정 컬럼을 사용한다.

## 프론트에서 사용하는 응답

병원 가입은 [병원 가입 신청 안내](hospital-registration.md)를 따른다. `/api/v1/hospital-applications`에서 담당자 계정·신청서·월~일 일정을 한 번에 저장하고, 승인 대기·반려 병원도 `/api/v1/hospital-applications/me`로 본인 신청을 조회할 수 있다. 이 경로는 승인된 병원 관리 경로인 `/api/v1/hospital/**`와 다르며, 로그인 여부와 현재 병원 역할을 확인한다.

로그인은 기존 `accessToken`, `tokenType`, `expiresIn`에 `role`, `accountStatus`, `approvalStatus`, `hospitalId`, `hospitalStatus`를 추가해 반환한다. `GET /api/v1/auth/me`는 id, email, name, phoneNumber와 같은 권한·승인 정보를 반환한다. 전화번호가 아직 없는 기존 계정은 phoneNumber가 null이며 신규 환자 가입에는 전화번호가 필수다.

| role | approvalStatus | hospitalStatus | hospitalId | 이동할 화면 |
|---|---|---|---|---|
| PATIENT | null | null | null | 환자용 병원 찾기 |
| HOSPITAL_ADMIN | PENDING | null | null | 병원 승인 대기 |
| HOSPITAL_ADMIN | REJECTED | null | null | 반려 안내 |
| HOSPITAL_ADMIN | APPROVED | ACTIVE | 승인된 소속 병원 ID | 병원 예약·환자 관리 |
| HOSPITAL_ADMIN | APPROVED | SUSPENDED | 승인된 소속 병원 ID | 이용 정지 안내 |
| SYSTEM_ADMIN | null | null | null | 관리자 화면 |

병원 역할인데 신청이 없거나, 승인된 병원과 계정 소속이 다르면 hospitalId는 null이다. 이 경우 병원 관리 화면으로 이동하지 않고 계정 정보 확인을 안내한다. 프론트는 JWT 내용을 해석하는 대신 로그인·내 정보 응답으로 페이지를 분기한다. 새로고침이나 상태 확인 시 `/auth/me`를 다시 조회한다.

accountStatus는 기존·신규 계정 모두 ACTIVE가 기본이다. 환자를 정지하면 SUSPENDED이며 위 역할별 분기보다 먼저 이용 정지 안내 화면을 표시한다. 정지 환자도 로그인·내 정보 조회는 가능하지만 서비스 경로는 403 ACCOUNT_SUSPENDED다. 병원·관리자는 이 회원 관리 정지 대상에서 제외하고 accountStatus=ACTIVE를 유지한다. 병원 자체 정지는 hospitalStatus로 구분한다.

## 서버에서 확인하는 내용

관리자 승인은 [병원 승인 안내](hospital-approval.md)를 따른다. 승인 시 신청 정보를 실제 병원·운영 일정에 복사하고 계정 소속과 심사 결과를 같은 트랜잭션으로 저장한다. 승인 대기 때 받은 토큰도 승인 후 다음 요청에서 현재 DB 상태로 권한을 받는다. 초기 관리자 계정은 별도 운영 절차로 준비하며 가입 요청의 role 값이나 이메일 도메인으로 SYSTEM_ADMIN을 부여하지 않는다.

1. JWT 서명, 발급자, 대상, 만료와 필수 값 형식을 확인한다.
2. 토큰의 계정 ID로 현재 DB의 계정·이용 상태와 병원 신청·실제 병원 이용 상태를 읽는다. 계정이 없으면 401이다.
3. ACTIVE 계정에 DB에서 확인한 역할을 적용한다. 정지 환자에는 업무 권한을 부여하지 않는다. 병원은 APPROVED이고 계정 소속과 승인 병원이 같고 실제 병원이 ACTIVE여야 병원 관리 권한을 받는다.
4. 이번 요청에서 확인한 계정 정보를 `AccountAuthenticationToken`에 보관해 내 정보 응답과 병원 소속 검사에 함께 사용한다.

토큰에 적힌 role이나 hospital_id만으로 접근 권한을 주지 않는다. 계정 삭제, 역할 변경, 계정 정지·해제와 승인·반려·소속·병원 정지 및 해제 변경은 **다음 요청에서** 다시 확인한다. 승인 대기 때 받은 토큰도 유효기간 안이라면 승인 후 다시 발급받을 필요 없이 내 정보를 조회해 현재 상태를 확인할 수 있다. 검사가 끝난 뒤 진행 중인 요청까지 취소하는 기능은 아니다.

계정·권한을 조회하는 DB 연결이나 트랜잭션이 실패하면 503 AUTHENTICATION_UNAVAILABLE을 반환한다. 계정이 없는 401과 구분하며 프론트는 토큰을 삭제하지 않고 재시도를 안내한다. DB가 복구되고 토큰이 아직 유효하면 같은 토큰으로 요청할 수 있다. DB의 현재 권한을 확인하지 못한 동안 업무 접근을 허용하지는 않는다.

| API 경로 | 허용 기준 |
|---|---|
| /api/v1/auth/me | 현재 DB 계정이 있는 로그인 회원. 미승인·반려·이용 정지 병원도 가능 |
| /api/v1/hospital-applications/me | 현재 역할이 HOSPITAL_ADMIN인 본인 계정. 미승인·반려·이용 정지 병원도 가능 |
| /api/v1/patient/** | 현재 역할이 PATIENT이고 accountStatus=ACTIVE |
| /api/v1/admin/** | 현재 역할이 SYSTEM_ADMIN |
| 그 외 비공개 경로 | 현재 계정이 있고 accountStatus=ACTIVE. 내 정보 조회는 정지 환자도 가능 |
| /api/v1/hospital/** | 현재 역할이 HOSPITAL_ADMIN이고 승인·소속 확인 완료 및 ACTIVE |

병원 ID를 받아 데이터를 조회·변경하는 서비스는 `HospitalAccess.requireOwnHospital(authentication, hospitalId)`를 호출해야 한다. 경로 권한 검사만으로 모든 병원 데이터가 자동으로 분리되지는 않는다. 이후 병원 조회 쿼리에도 확인된 소속 ID를 사용한다.

병원 이용 정지·해제와 마지막 처리 기록은 [관리자 병원 관리 안내](hospital-management.md)를 따른다. 정지돼도 승인·소속은 유지하며 로그인·내 정보·본인 신청 조회가 가능하다.

환자 이용 정지·해제와 마스킹한 관리자 목록은 [관리자 회원 관리 안내](patient-management.md)를 따른다.

## 오류와 기존 인증 설정

- 401 UNAUTHORIZED: 토큰 없음·잘못된 토큰·만료·삭제된 계정
- 401 INVALID_CREDENTIALS: 이메일 또는 비밀번호 불일치
- 403 HOSPITAL_APPROVAL_REQUIRED: 병원 계정의 승인·소속이 확인되지 않은 병원 관리 요청
- 403 ACCOUNT_SUSPENDED: 정지 환자의 서비스 경로 접근
- 403 HOSPITAL_SUSPENDED: 정지된 병원의 병원 관리 경로 접근
- 403 ACCESS_DENIED: 다른 회원 권한의 경로 또는 다른 병원에 대한 요청
- 404 APPLICATION_NOT_FOUND: 로그인한 병원 계정의 신청서가 없음
- 503 AUTHENTICATION_UNAVAILABLE: 인증 중 현재 계정·권한 DB를 조회할 수 없음. 토큰 유지 후 재시도

오류는 기존 `{code, message, requestId}` 형식을 유지한다. 비밀번호는 UTF-8 8~72바이트, BCrypt 비용 12로 저장한다. 이메일은 앞뒤 공백 제거·소문자 변환 후 DB에서 중복을 차단한다.

JWT는 HS256, issuer=barobom-api, audience=barobom-client, 유효기간 900초다. access token만 제공하며 토큰 재발급·개별 토큰 폐기 목록·로그인 시도 제한은 이번 작업에 포함하지 않는다. 로그아웃 시 프론트는 토큰을 삭제한다. 전화번호·이메일 인증과 승인 결과 메일 발송도 추가하지 않는다.

프론트는 `Authorization: Bearer` 헤더를 사용한다. 쿠키 세션은 사용하지 않으며 CORS에 등록한 프론트 출처만 허용한다. 실제 배포 프론트 주소가 정해지면 CORS_ALLOWED_ORIGINS에 추가한다.

## 검증

`python3 scripts/verify.py <실행-ID>`로 실제 임시 MySQL에서 검증한다. 테스트용 병원·관리자 계정과 심사 상태는 테스트 DB에 직접 준비하고 로그인·권한 필터·DB 조회는 실제 코드를 사용한다. 접근 확인 컨트롤러는 테스트에서만 등록되며 운영 API로 공개되지 않는다. 로그·결과 JSON은 별도 보관하지 않는다.
