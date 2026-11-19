# 병원 가입 신청

병원 가입 화면의 담당자·병원 정보와 운영 일정을 마지막 신청 버튼에서 한 번에 제출한다. 담당자 계정, 신청서, 월~일 일정 7행은 함께 저장되고 하나라도 실패하면 모두 롤백된다. 실제 병원과 실제 운영 일정은 관리자 승인 단계에서 생성하며, 현재 단계에서는 만들지 않는다.

## API

| API | 인증·역할 | 목적 | 성공 |
|---|---|---|---|
| GET /api/v1/departments | 없음 | 가입 가능한 진료과 코드·한글명 10개 조회 | 200 |
| GET /api/v1/hospital-applications/policy | 없음 | 세 필수 동의의 현재 버전 조회 | 200 |
| POST /api/v1/hospital-applications | 없음 | 담당자 계정·병원 가입 신청·일정 접수 | 201 |
| GET /api/v1/hospital-applications/me | 공통 로그인한 병원 계정 | 본인 신청·현재 심사 결과 조회 | 200 |

승인 전 병원도 본인 신청을 읽어야 하므로 `/api/v1/hospital/**` 경로를 사용하지 않는다. `/me`는 인증된 현재 계정 ID와 DB 역할로 조회하며 신청 ID·계정 ID를 입력받지 않는다. 다른 신청을 ID로 읽는 공개 API는 없다. 환자·플랫폼 관리자에게는 403이다. 관리자 전체 조회·승인은 별도 [관리자 심사 API](hospital-approval.md)를 사용한다.

## 동의와 요청 예시

정책 조회 응답의 현재 개발용 값은 다음과 같다. 각 버전에 맞는 안내 본문을 프론트에서 표시하고 사용자가 동의하면 해당 버전을 제출한다. 안내 본문 변경 시 버전도 함께 갱신한다.

```json
{ "termsVersion": "v1", "privacyVersion": "v1", "hospitalInfoAgreementVersion": "v1" }
```

아래는 실제 개인·병원 정보가 아닌 형식 설명용 요청이다. `account`는 환자 가입과 같은 계정 입력 형식을 재사용하지만 결과 역할은 서버에서 HOSPITAL_ADMIN으로 고정한다. 비밀번호 확인은 프론트에서 비교한다.

```json
{
  "account": {
    "email": "clinic@example.invalid",
    "password": "<입력한 비밀번호>",
    "name": "가상 담당자",
    "phoneNumber": "010-0000-0000",
    "agreements": {
      "termsAgreed": true,
      "termsVersion": "v1",
      "privacyAgreed": true,
      "privacyVersion": "v1"
    }
  },
  "hospital": {
    "name": "가상 병원",
    "departmentCode": "INTERNAL_MEDICINE",
    "businessRegistrationNumber": "000-00-00000",
    "address": "가상 주소 1",
    "addressDetail": "가상 3층",
    "phoneNumber": "02-000-0000",
    "latitude": 37.4765,
    "longitude": 126.9816
  },
  "hospitalInfoAgreement": { "agreed": true, "version": "v1" },
  "operatingHours": [
    { "dayOfWeek": 1, "closed": false, "openTime": "09:00", "closeTime": "18:30", "breakStart": "13:00", "breakEnd": "14:00" },
    { "dayOfWeek": 2, "closed": false, "openTime": "09:00", "closeTime": "18:30", "breakStart": "13:00", "breakEnd": "14:00" },
    { "dayOfWeek": 3, "closed": false, "openTime": "09:00", "closeTime": "18:30", "breakStart": "13:00", "breakEnd": "14:00" },
    { "dayOfWeek": 4, "closed": false, "openTime": "09:00", "closeTime": "18:30", "breakStart": "13:00", "breakEnd": "14:00" },
    { "dayOfWeek": 5, "closed": false, "openTime": "09:00", "closeTime": "18:30", "breakStart": "13:00", "breakEnd": "14:00" },
    { "dayOfWeek": 6, "closed": false, "openTime": "09:00", "closeTime": "18:30", "breakStart": "13:00", "breakEnd": "14:00" },
    { "dayOfWeek": 7, "closed": true, "openTime": null, "closeTime": null, "breakStart": null, "breakEnd": null }
  ]
}
```

피그마처럼 공통 진료 시간·점심시간과 휴무 요일만 입력받는 경우 프론트에서 7개 요일로 펼쳐 보낸다. 휴무일은 모든 시간을 null로 보내고, 다른 요일은 같은 입력 시간을 복사한다. 서버는 이를 요일별로 저장하므로 승인 이후 요일별 운영 일정 변경에도 사용할 수 있다.

## 입력 규칙

| 항목 | 규칙 |
|---|---|
| 계정 | 이름·이메일·담당자 휴대전화·비밀번호·두 공통 동의 필수. 환자 가입과 같은 규칙 |
| 비밀번호 | UTF-8 8~72바이트. 앞뒤 공백도 비밀번호 일부로 유지 |
| 담당자 휴대전화 | 010 숫자 11자리 또는 010-0000-0000. 숫자만 저장 |
| 병원명·주소 | 각각 최대 100자·255자. 상세 주소는 선택, 최대 100자 |
| 진료과 코드 | 아래 `DepartmentCode` 10개 중 하나. 누락·목록 밖 코드·소문자·숫자는 400 INVALID_REQUEST |
| 좌표 | latitude(-90~90)·longitude(-180~180) 숫자 필수. 프론트가 카카오 주소 검색 결과(y=위도, x=경도)로 채우며 소수 7자리로 반올림해 저장 |
| 사업자등록번호 | 숫자 10자리 또는 000-00-00000. 숫자만 저장하며 외부 사업자 확인·검증은 하지 않음 |
| 병원 대표 전화 | 0으로 시작하는 숫자 9~12자리 또는 지역번호-국번-번호. 02·지역번호·010·0507 형식을 지원하고 숫자만 저장 |
| 세 필수 동의 | 모두 true와 현재 버전이 필요. 세 동의 시각은 같은 서버 시각으로 저장 |
| 운영 일정 | 월=1~일=7이 중복·누락 없이 7개. 시간은 00:00~23:59의 HH:mm이며 초 단위·자정 넘김 진료는 지원하지 않음 |
| 휴무·점심시간 | 휴무일의 시간은 모두 null. 진료일은 시작 < 종료. 점심은 두 값 모두 없거나 진료 시간 안의 시작 < 종료 |

표시용 문자열의 앞뒤 공백을 제거한다. 주소는 기본·상세 주소 문자열로 저장하고, 좌표는 프론트가 기본 주소를 카카오 주소 검색으로 변환해 함께 보낸다. 서버는 카카오 API 키·지오코딩 없이 받은 좌표를 저장만 하므로 주소와 좌표는 같은 검색 결과에서 가져와야 한다. 응답의 `hospital`에도 latitude·longitude가 포함되며 좌표 저장 기능 이전의 신청은 null이다.

## 가입 시 허용하는 진료과

| 진료과 | departmentCode |
|---|---|
| 내과 | INTERNAL_MEDICINE |
| 소아청소년과 | PEDIATRICS |
| 이비인후과 | ENT |
| 피부과 | DERMATOLOGY |
| 정형외과 | ORTHOPEDICS |
| 가정의학과 | FAMILY_MEDICINE |
| 안과 | OPHTHALMOLOGY |
| 치과 | DENTISTRY |
| 신경과 | NEUROLOGY |
| 비뇨의학과 | UROLOGY |

프론트는 로그인 없이 `GET /api/v1/departments`를 호출해 위 10개 진료과를 `[{"code":"INTERNAL_MEDICINE","name":"내과"}, ...]` 배열로 받는다. 본문과 검색·페이지 조건은 없고 enum 선언 순서대로 반환한다. `name`을 선택 목록에 표시하고 선택한 `code`를 `hospital.departmentCode`에 보낸다. Swagger에서는 `department-controller`에서 조회할 수 있다.

목록 조회와 가입 요청의 문서 모델 `HospitalSignupInput`은 같은 `DepartmentCode` enum을 사용한다. 한글명도 이 enum에만 정의하며 코드 문자열은 기존과 같다. 공개 목록은 DB를 읽거나 변경하지 않고, 가입 검증도 그대로 코드 누락·목록 밖 코드·소문자·숫자 입력을 계정 저장 전에 거절한다.

조회 응답의 문서 모델은 기존 `HospitalInput`을 유지한다. 과거에 가입이 허용된 다른 진료과 코드도 저장된 문자열 그대로 조회·승인할 수 있다. DB 컬럼은 VARCHAR를 유지하며 enum 순서를 저장하거나 기존 데이터를 일괄 변경하지 않는다.

## 성공 응답과 화면 이동

201 응답은 `id`, `status`, `applicant`, `hospital`, `operatingHours`, `submittedAt`, `reviewedAt`, `rejectionReason`, `hospitalId`다. 신규 신청의 status는 PENDING, hospitalId·reviewedAt·rejectionReason은 null이다. applicant에는 담당자 id·email·name·phoneNumber만 있고 비밀번호·동의 기록·토큰은 없다. 운영 일정은 월요일부터 정렬하고 시간은 HH:mm으로 반환한다.

접수 성공 후 로그인 화면으로 이동한다. 공통 로그인 응답의 role은 HOSPITAL_ADMIN, approvalStatus는 PENDING, hospitalId는 null이다. `/hospital-applications/me`와 `/auth/me`는 가능하고 `/hospital/**`는 HOSPITAL_APPROVAL_REQUIRED로 차단한다.

본인 신청 조회는 담당자 정보·신청 당시 병원 정보·운영 일정·현재 status·submittedAt·reviewedAt·rejectionReason·확인된 hospitalId를 반환한다. 인증 때 확인한 계정 소속과 조회 시점의 승인 병원이 같을 때만 hospitalId를 제공한다. 관리자가 심사한 뒤 기존 토큰으로 다시 조회하면 최신 상태와 반려 사유·승인 소속을 확인할 수 있다.

## 오류와 중복 기준

| HTTP·code | 의미 |
|---|---|
| 400 INVALID_REQUEST | 필수 입력·동의 누락, 형식·길이·일정 오류 |
| 400 AGREEMENT_VERSION_MISMATCH | 공통 동의 또는 병원 정보 동의가 현재 버전과 다름 |
| 409 EMAIL_EXISTS | 환자·병원을 포함해 이미 사용 중인 이메일. 기존 계정·신청을 수정하지 않음 |
| 409 HOSPITAL_ALREADY_REGISTERED | 같은 사업자등록번호로 이미 승인된 병원이 있음 |
| 401 UNAUTHORIZED | 본인 신청 조회의 로그인 없음·토큰 만료·유효하지 않은 계정 |
| 403 ACCESS_DENIED | 환자·플랫폼 관리자의 본인 병원 신청 조회 |
| 404 APPLICATION_NOT_FOUND | 병원 계정은 있지만 신청서가 없음 |
| 503 AUTHENTICATION_UNAVAILABLE | 인증 중 계정 상태 조회 장애. 토큰을 유지하고 재시도 |

같은 사업자 번호를 다른 이메일로 제출한 미승인 신청은 별도로 접수한다. 최종 승인 서비스와 hospitals의 UNIQUE 제약이 중복 병원 생성을 막는다. 이미 등록된 병원인지 먼저 확인하지만 접수 이후 다른 신청이 승인될 수도 있으므로 신청 접수가 최종 승인을 보장하지 않는다.

반려 후 수정·재신청, 이메일·전화 인증, 승인 결과 이메일 발송, 예약 생성은 이번 범위가 아니다. 피그마의 이메일 안내 문구는 현재 서버 기능과 차이가 있다. 화면에서는 로그인 후 상태 확인을 안내한다.
