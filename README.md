# 바로봄 백엔드

Spring Boot 기반의 병원 예약 서비스 API입니다. 현재 범위는 서버 기반과 MySQL 연결입니다.

## 기술 기준

- Java 17 / Spring Boot 3.5.16 / Gradle Wrapper 8.14.5
- MySQL 8.4 / Flyway / JPA (`ddl-auto=validate`)
- API: `/api/v1/system/info`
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
