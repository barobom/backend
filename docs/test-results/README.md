# 실행 결과

| 실행 ID | 목적 | 환경·명령 | 관측 결과 | 정리 |
|---|---|---|---|---|
| [FOUNDATION-20261105-R1](FOUNDATION-20261105-R1/execution.log) | PostgreSQL 마이그레이션·readiness | 로컬 Java 17 / PostgreSQL 17, `./gradlew clean build --no-daemon` | 2개 통과, 실패 0개, 29.26초 | 임시 DB 종료 완료 |

실행 시각은 KST(+09:00)이다. 비밀번호와 임시 접속 주소는 기록 전에 제거했다. 이 결과는 로컬 검증이며 클라우드 배포 결과가 아니다.

| 실행 ID | 결과 | 관측·해석 | 정리 |
|---|---|---|---|
| [AUTH-20261105-R1](AUTH-20261105-R1/execution.log) | 컴파일 중단, 테스트 0개 | 테스트 요청 빌더 import 누락 | DB 종료 |
| [AUTH-20261105-R2](AUTH-20261105-R2/execution.log) | 12개 중 11개 통과, 1개 실패 | 허용 출처 CORS bean이 Security 필터에 연결되지 않음 | DB 종료 |
| [AUTH-20261105-R3](AUTH-20261105-R3/execution.log) | 12개 통과, 실패 0개, 19.47초 | CORS 명시 연결 후 가입 경쟁 조건·JWT 만료/audience·환자/병원 경계·Swagger 통과 | DB 종료 |

## 확정 DB: MySQL

앞선 PostgreSQL 결과는 DB 결정 이전 구성의 결과다. 현재 구성은 MySQL 8.4이며 아래 실행으로 검증했다.

| 실행 ID | 결과 | 원인·해석 | 정리 |
|---|---|---|---|
| [MYSQL-20261105-R1](MYSQL-20261105-R1/execution.log) | 12개 실패, 34.68초 | 격리 DB 이름과 앱 catalog가 달라 Flyway 접근 거부 | DB 종료 |
| [MYSQL-20261105-R2](MYSQL-20261105-R2/execution.log) | 12개 통과, 실패 0개, 27.06초 | DB 이름 일치 및 실제 사용자 접속 준비 확인 후 가입·JWT·소속 병원·CORS·Swagger 검증 | DB 종료 |
