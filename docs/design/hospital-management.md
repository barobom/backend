# 관리자 병원 관리

[피그마 병원 관리 화면](https://www.figma.com/design/RVkHZNTcMeEtDdupAsOCa3?node-id=160-2009)에 맞춘 병원명 검색·목록·상세·이용 정지·해제 기능이다. 공통 로그인한 SYSTEM_ADMIN만 사용한다. 승인 대기·반려 신청은 실제 병원이 아니므로 이 목록에 나오지 않는다.

## API

| 메서드·경로 | 역할 | 요청 | 응답·기타사항 |
|---|---|---|---|
| GET /api/v1/admin/hospitals | 병원명 검색과 표 조회 | keyword 선택, page 기본 0, size 기본 20 | items·page·size·totalElements·totalPages·hasNext. ACTIVE·SUSPENDED 모두 조회 |
| GET /api/v1/admin/hospitals/{id} | 선택한 병원의 현재 상세 조회 | 목록의 실제 병원 id(UUID), 본문 없음 | hospital·manager·operatingHours·status·signupApplication 등. 정지된 병원도 조회 가능 |
| PATCH /api/v1/admin/hospitals/{id}/status | 정지 또는 해제 | `{ "status": "SUSPENDED" }` 또는 `{ "status": "ACTIVE" }` | id·status·statusChangedBy·statusChangedAt. 처리자·시각은 서버가 기록 |

검색어는 앞뒤 공백을 제거하고 병원명에 포함되는 글자로 검색한다. 미입력·공백은 전체 조회이며 최대 100자다. `%`, `_`, 역슬래시는 일반 검색 문자로 취급한다. 정렬은 병원명 오름차순·동일 이름은 ID 오름차순으로 고정한다. 검색 조건에 맞는 전체 건수가 totalElements다. page는 0 이상, size는 1~50이며 DB에서 처리할 수 없는 큰 오프셋은 400이다. 범위를 벗어난 정상 페이지는 빈 items와 검색 전체 건수를 반환한다.

| 목록 필드 | 화면에서 하는 일 |
|---|---|
| id | 정지·해제할 실제 병원 식별자 |
| hospitalName, departmentCode | 병원명과 진료과. 진료과 코드의 표시 이름은 프론트에서 변환 |
| address, addressDetail | 저장된 주소와 상세 주소. 좌표는 가입 신청 때 프론트가 카카오 주소 검색으로 변환해 보낸 값을 저장 |
| phoneNumber | 담당자 개인 휴대전화가 아닌 병원 대표 전화 |
| todayReservationCount | Asia/Seoul 오늘 날짜의 취소 제외 예약 수. 목록 병원 ID를 IN으로 묶은 집계 한 번으로 구하며 예약이 없으면 0 |
| status | ACTIVE는 ‘승인 완료’, SUSPENDED는 ‘이용 정지’로 표시 |

사업자등록번호·계정 이메일·개인 전화번호·비밀번호·동의 기록은 목록에 포함하지 않는다.

## 병원 상세

목록 행을 선택하면 `GET /api/v1/admin/hospitals/{id}`를 호출한다. Swagger에서는 `HospitalManagementController`의 **관리자 병원 상세 조회**를 찾으면 된다. `{id}`는 목록 응답의 병원 ID이며 가입 신청 ID가 아니다. Bearer 토큰의 역할이 SYSTEM_ADMIN이어야 한다.

| 응답 필드 | 화면 표시와 의미 |
|---|---|
| id, status | 실제 병원 ID와 현재 이용 상태. ACTIVE는 승인 완료, SUSPENDED는 이용 정지로 표시 |
| hospital | 현재 병원명(name)·진료과 코드(departmentCode)·사업자등록번호(businessRegistrationNumber)·주소(address, addressDetail)·대표 전화(phoneNumber)·좌표(latitude, longitude) |
| manager | 가입 담당자의 현재 계정 id·name·email·maskedPhoneNumber. 휴대전화 원문은 반환하지 않음 |
| operatingHours | 현재 월요일(1)~일요일(7) 순의 요일별 일정. dayOfWeek·closed·openTime·closeTime·breakStart·breakEnd |
| timezone | 운영 시각의 기준인 Asia/Seoul. 시간은 HH:mm, 휴무일의 진료 시각과 점심시간이 없는 날의 점심 시각은 null |
| todayReservationCount | 목록과 같은 오늘의 취소 제외 예약 수. 예약이 없으면 0 |
| signupApplication | 승인된 신청 id·submittedAt(신청일)·approvedAt(승인일)·approvedBy(심사 관리자 ID) |
| createdAt, updatedAt | 실제 병원 등록·최종 수정 시각 |
| statusChangedBy, statusChangedAt | 마지막 이용 정지·해제 처리자와 시각. 변경 이력이 없으면 null |

병원 정보와 운영 일정은 `hospitals`·`hospital_operating_hours`에서 읽는다. 가입 신청 상세가 보여 주는 신청 당시 정보와 다를 수 있으며, 이 조회로 신청서나 병원 데이터를 수정하지 않는다. 임시 휴무 목록은 이 응답에 포함하지 않는다.

가입 신청 없이 등록된 기존 병원은 signupApplication과 manager가 null일 수 있고 운영 일정이 없으면 operatingHours는 빈 배열이다. 좌표가 없는 기존 병원은 latitude·longitude가 null이다. 담당자 계정의 현재 권한·소속이 해당 병원과 일치하지 않아도 manager=null로 응답하므로 화면에서 ‘정보 없음’으로 처리한다. 이름·이메일·마스킹 연락처는 가입 신청 당시의 별도 사본이 아닌 현재 담당자 계정 값이다.

새 테이블이나 컬럼은 추가하지 않는다. 승인 병원 ID에 이미 있는 고유 인덱스로 신청을 찾고, 현재 담당자·요일별 일정·오늘 예약 집계를 조회해 상세 응답을 만든다.

## 화면 연결 순서

1. 관리자 로그인 후 목록을 조회한다. 검색어를 변경하면 page=0으로 다시 요청한다.
2. 병원 행을 누르면 목록의 id로 상세를 조회하고 병원 정보·담당자·운영 일정·상태를 표시한다.
3. ACTIVE 행의 ‘정지’ 버튼은 status=SUSPENDED를, SUSPENDED 행의 ‘해제’ 버튼은 status=ACTIVE를 보낸다. 상세 조회는 이 상태를 변경하지 않는다.
4. 변경 성공 후 현재 검색 조건의 목록과 선택한 상세를 다시 읽는다. 같은 상태를 반복 요청하면 200과 기존 마지막 처리 기록을 반환한다.
5. 404면 현재 목록을 다시 읽고, 401은 재로그인, 403은 관리자 권한 확인을 안내한다.

상태를 반전하는 토글 요청이 아니라 목표 상태를 지정한다. 따라서 전송 재시도로 정지가 다시 해제되는 일이 없다. 서로 다른 관리자가 반대 상태를 요청하면 병원 행의 잠금을 획득한 순서대로 처리하며 마지막 실제 변경 상태가 남는다. 과거 화면의 버전을 비교해 충돌을 거부하는 기능은 아니다.

## 정지와 승인 상태의 차이

가입 신청의 approvalStatus는 PENDING·APPROVED·REJECTED이고 실제 병원의 hospitalStatus는 ACTIVE·SUSPENDED다. 정지는 승인을 취소하거나 담당자의 역할·소속을 지우지 않는다. 신청 스냅샷과 운영 일정도 유지한다. V4 마이그레이션은 기존 병원을 ACTIVE로 보존하며 새 승인 병원도 ACTIVE로 시작한다. 이미 적용한 V1~V3 SQL은 수정하지 않는다.

로그인·`/api/v1/auth/me` 응답에 hospitalStatus를 추가한다. 승인·소속·실제 병원이 확인되면 정지 상태에서도 hospitalId를 안내용으로 반환한다. 환자·플랫폼 관리자와 승인·소속 미확인 병원은 hospitalStatus=null이다. hospitalId가 있다는 이유만으로 병원 관리 화면으로 보내면 안 된다.

| 현재 병원 상태 | 프론트 이동 | 서버 접근 |
|---|---|---|
| APPROVED + ACTIVE + 유효 소속 | 병원 관리 화면 | 본인 병원의 업무 경로 허용 |
| APPROVED + SUSPENDED + 유효 소속 | 이용 정지 안내 화면 | 업무 경로 403 HOSPITAL_SUSPENDED |
| PENDING 또는 REJECTED | 승인 대기·반려 안내 | 업무 경로 403 HOSPITAL_APPROVAL_REQUIRED |
| 승인·소속 불일치 또는 실제 병원 없음 | 계정 확인 안내 | 업무 경로 403 HOSPITAL_APPROVAL_REQUIRED |

정지된 병원도 공통 로그인·내 정보·본인 신청 조회는 가능하다. JWT의 과거 권한 대신 요청마다 DB를 읽으므로 정지·해제 완료 후 시작한 다음 인증 요청에 기존 토큰도 반영된다. 이미 인증을 끝낸 진행 중 요청을 취소하지는 않는다. 정지된 병원은 병원 업무 API에 접근할 수 없지만, 플랫폼 관리자는 이 상세 API로 병원 정보를 계속 확인할 수 있다. 이용 정지는 기존 예약을 자동으로 취소하지 않는다.

## 저장과 오류

hospitals에 status와 마지막 status_changed_by·status_changed_at만 추가한다. 이력 전체나 정지 사유를 받는 화면은 현재 범위가 아니다. 처음 ACTIVE인 병원은 마지막 처리자가 null이고, 한 번이라도 정지·해제하면 서버 관리자 ID와 UTC 시각을 함께 저장한다. DB는 상태 범위·처리 기록 쌍·처리자 존재를 제약한다.

변경 트랜잭션은 병원 행 잠금 → 현재 관리자 계정 잠금·역할 재확인 → 상태·기록 저장 순서다. 저장이 실패하면 상태와 마지막 처리 기록이 함께 롤백된다. 같은 상태 요청은 저장된 처리자·시각을 덮어쓰지 않는다.

| HTTP·code | 의미 |
|---|---|
| 400 INVALID_REQUEST | 검색·페이지·UUID·상태 입력 오류. 상태는 문자열 ACTIVE·SUSPENDED만 허용 |
| 401 UNAUTHORIZED | 인증 없음·만료·잘못된 토큰 |
| 403 ACCESS_DENIED | SYSTEM_ADMIN 권한 없음 |
| 403 HOSPITAL_SUSPENDED | 정지된 병원의 병원 업무 경로 접근 |
| 404 HOSPITAL_NOT_FOUND | 실제 병원 없음 |
| 500 INTERNAL_ERROR | 상태 저장 등 내부 처리 실패. 상태·처리 기록은 함께 롤백 |
| 503 AUTHENTICATION_UNAVAILABLE | 인증 단계에서 현재 계정 상태 조회 장애. 토큰 유지 후 재시도 |

Swagger의 현재 실행 API에서 요청·응답·Bearer 인증을 확인한다. `/contracts/mvp-openapi-draft.json`은 업무 API 설계 초안이며 구현된 operation의 실제 계약은 `/v3/api-docs`가 기준이다. 테스트는 임시 MySQL·가상 계정만 사용하며 실행 로그·결과 JSON을 별도로 저장하지 않는다.
