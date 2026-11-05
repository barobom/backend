# 바로봄 백엔드

Spring Boot 기반의 병원 예약 서비스 API입니다. 현재 범위는 서버 기반과 PostgreSQL 연결입니다.

## 기술 기준

- Java 17 / Spring Boot 3.5.16 / Gradle Wrapper 8.14.5
- PostgreSQL 17 / Flyway / JPA (`ddl-auto=validate`)
- API: `/api/v1/system/info`
- 상태 확인: `/actuator/health/liveness`, `/actuator/health/readiness`

## 로컬 실행

```bash
python3 scripts/dev_env.py
docker compose --env-file .env up -d db
./gradlew bootRun
```

기본 서버 포트는 8080, 로컬 DB 포트는 55440입니다. `.env`는 Git에서 제외하며 비밀번호를 출력하지 않습니다.

## 검증

테스트는 H2 대신 격리된 실제 PostgreSQL을 사용합니다. `TEST_DATABASE_URL`, `TEST_DATABASE_USERNAME`,
`TEST_DATABASE_PASSWORD`를 테스트 DB에 맞춘 다음 실행합니다.

```bash
./gradlew clean build
```

readiness는 DB 연결을 확인하지만 외부 응답에 DB 주소·사용자·상세 상태를 노출하지 않습니다.
업무 테이블은 `barobom` 스키마에, Flyway 이력은 `public` 스키마에 유지합니다.
