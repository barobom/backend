# 바로봄 백엔드

Spring Boot 기반 병원 예약 프로젝트의 1~4단계 기반입니다. MySQL·개발 환경·오류 처리·환자 인증/권한·GCP VM 자동 배포·Swagger와 프론트 연동 계약을 제공합니다. 예약·병원 검색·환자 관리 업무는 설계 초안 단계입니다.

- [개발 Swagger](https://barobom.34-22-92-131.sslip.io/swagger-ui/index.html)
- [실행 API JSON](https://barobom.34-22-92-131.sslip.io/v3/api-docs)
- [미구현 업무 계약 JSON](https://barobom.34-22-92-131.sslip.io/contracts/mvp-openapi-draft.json)
- [프론트 연동 안내](docs/api/frontend-integration.md)
- [VM 배포·로그·복구 안내](docs/design/deployment.md)
- [실행별 검증 증거](docs/test-results/README.md)

## 기술 기준

- Java 17 / Spring Boot 3.5.16 / Gradle Wrapper 8.14.5
- MySQL 8.4 / Flyway / JPA (`ddl-auto=validate`)
- 인증: `/api/v1/auth/signup`, `/api/v1/auth/login`, `/api/v1/auth/me`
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
실행 ID는 매번 다르게 지정합니다.

```bash
python3 scripts/verify.py LOCAL-FOUNDATION-R1
```

readiness는 DB 연결을 확인하지만 외부 응답에 DB 주소·사용자·상세 상태를 노출하지 않습니다.
앱 테이블과 Flyway 이력은 모두 MySQL의 `barobom` 데이터베이스에 유지합니다.

## 개발 배포

GCP e2-small VM 1대(메모리 2 GiB / 디스크 20 GiB)에서 앱·MySQL 8.4·Caddy를 실행합니다. `main` 또는 `release/dev` push 시 실제 MySQL 통합 빌드와 이미지 검사를 통과한 JAR만 OIDC·IAP를 통해 자동 배포합니다. 기능 PR은 검토를 위해 열린 상태이며 현재 실행 서버는 개발 통합 브랜치에서 배포했습니다.

[자동 배포 실행](https://github.com/barobom/backend/actions/runs/42037380442)에서 통합 테스트 14개·이미지 검사 7개·HTTPS 4개 경로를 확인했습니다. 후속 외부 계약/CORS 6개와 VM 실행 점검 7개도 통과했습니다. 최종 앱 소스는 `dc824a1214480c9bb2b1e217b46b34548a6567cb`이며 이후 문서·담당자 접속 설정 변경과 구분합니다.

공개 가입은 PATIENT만 생성합니다. 병원 승인, refresh token, 즉시 토큰 폐기, 로그인 시도 제한과 실제 업무 기능은 후속 범위입니다. 개발 VM·디스크·공개 IPv4는 상시 과금됩니다. 단일 VM과 개발용 외부 DNS를 사용하며 실제 환자 데이터 운영과 백업 복원을 검증한 구성이 아닙니다.
