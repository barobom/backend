# 바로봄 백엔드

Spring Boot 기반 병원 예약 백엔드입니다. MySQL·개발 환경·오류 처리·환자 가입·병원 가입 신청·관리자 승인·병원 검색 및 이용 정지/해제·환자 검색 및 회원 관리·공통 인증/권한·환자용 지도 병원 탐색·예약·병원 예약 관리·GCP VM 자동 배포·Swagger를 제공합니다.

- [개발 Swagger](https://barobom.34-22-92-131.sslip.io/swagger-ui/index.html)
- [실행 API JSON](https://barobom.34-22-92-131.sslip.io/v3/api-docs)
- [업무 API 설계 초안 JSON](https://barobom.34-22-92-131.sslip.io/contracts/mvp-openapi-draft.json)
- [관리자 회원 관리](docs/design/patient-management.md)
- [관리자 병원 관리](docs/design/hospital-management.md)
- [프론트 연동 안내](docs/api/frontend-integration.md)
- [병원 가입 신청 API와 요청 예시](docs/design/hospital-registration.md)
- [관리자 병원 승인 API와 처리 기준](docs/design/hospital-approval.md)
- [VM 배포·로그·복구 안내](docs/design/deployment.md)

## 기술 기준

- Java 17 / Spring Boot 3.5.16 / Gradle Wrapper 8.14.5
- MySQL 8.4 / Flyway / JPA (`ddl-auto=validate`)
- 인증: `/api/v1/auth/signup-policy`, `/api/v1/auth/signup`, `/api/v1/auth/login`, `/api/v1/auth/me`
- 병원 가입: `/api/v1/hospital-applications/policy`, `/api/v1/hospital-applications`, `/api/v1/hospital-applications/me`
- 관리자 심사: `/api/v1/admin/hospital-applications`의 상태별 건수·목록·상세·승인·반려
- 관리자 병원 관리: `GET /api/v1/admin/hospitals` 검색·목록, `PATCH /api/v1/admin/hospitals/{id}/status` 이용 정지·해제
- 관리자 회원 관리: `GET /api/v1/admin/patients` 이름·이메일 검색과 마스킹 목록, `PATCH /api/v1/admin/patients/{id}/status` 이용 정지·해제
- 시스템 정보: `/api/v1/system/info`
- 상태 확인: `/actuator/health/liveness`, `/actuator/health/readiness`

## 로컬 실행

```bash
python3 scripts/dev_env.py
docker compose --env-file .env up -d db
./gradlew bootRun
```

기본 서버 포트는 8080, 로컬 DB 포트는 53306입니다. `.env`는 Git에서 제외하며 비밀번호를 출력하지 않습니다.

## 검증

검증 스크립트가 격리된 MySQL 8.4와 임시 인증 값을 준비하고 빌드 후 DB를 정리합니다.
실행 ID는 콘솔에서 해당 실행을 구분하는 표식입니다. 결과 파일은 별도로 저장하지 않습니다.

```bash
python3 scripts/verify.py LOCAL-FOUNDATION-R1
```

readiness는 DB 연결을 확인하지만 외부 응답에 DB 주소·사용자·상세 상태를 노출하지 않습니다.
앱 테이블과 Flyway 이력은 모두 MySQL의 `barobom` 데이터베이스에 유지합니다.

## 개발 배포

GCP e2-small VM 1대(메모리 2 GiB / 디스크 20 GiB)에서 앱·MySQL 8.4·Caddy를 실행합니다. `main` push 시 실제 MySQL 통합 빌드와 이미지 검사를 통과한 JAR만 OIDC·IAP를 통해 자동 배포합니다. 모든 PR은 최신 `main`을 기준으로 만들고 `main`으로 병합합니다. CI 통과 후 병합하면 자동 배포됩니다. `release/dev`는 이전 검증용 브랜치이며 앞으로 배포에 사용하지 않습니다.

환자 가입은 PATIENT를, 병원 가입 신청은 hospitalId가 없는 HOSPITAL_ADMIN을 생성합니다. 관리자가 승인하면 실제 병원·운영 일정을 만들고 담당자 소속을 연결합니다. 초기 SYSTEM_ADMIN은 운영자가 별도로 준비하며 공개 관리자 가입 API는 없습니다. refresh token, 즉시 토큰 폐기, 로그인 시도 제한, 병원 가입 승인·반려 결과 메일 발송은 후속 범위입니다. 개발 VM·디스크·공개 IPv4는 상시 과금됩니다. 단일 VM과 개발용 외부 DNS를 사용하며 실제 환자 데이터 운영과 백업 복원을 검증한 구성이 아닙니다.
