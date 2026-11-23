# 팀원 DataGrip 접속

팀원은 본인 Google 계정으로 IAP DB 터널을 열고, 개인별 MySQL 계정으로 접속한다. 접속할 프로젝트·VM·zone·DB 사용자명·본인 비밀번호를 조회할 Secret 이름은 담당자가 별도로 전달한다.

## 최초 설정

- VM의 root 전용 `runtime.env`에 `DATABASE_BIND_ADDRESS`를 해당 VM의 기본 내부 IPv4 주소로 지정한다. Compose 적용 시 MySQL 3306을 그 주소에 연결한다. 미설정 환경은 `127.0.0.1`만 사용한다.
- VPC 방화벽은 해당 VM의 MySQL 포트에 IAP 대역 `35.235.240.0/20`만 허용한다.
- 팀원에게 VM 조회에 필요한 `compute.instances.get`·`compute.instances.list`와, 해당 내부 주소의 3306 포트로 제한한 `roles/iap.tunnelResourceAccessor`를 부여한다.
- 개인별 MySQL 계정은 SSL 연결을 요구하고, 바로봄 업무 테이블에 `SELECT`·`INSERT`·`UPDATE`를 부여한다. Flyway 이력은 조회만 허용한다. 테이블이 추가되면 새 테이블의 권한도 확인한다.
- 비밀번호는 개인별 Secret Manager 비밀에 보관하고 해당 팀원에게만 비밀 읽기 권한을 부여한다. 비밀번호·앱 실행 계정·루트 DB 계정은 저장소나 접속 안내에 넣지 않는다.

VM 셸에 접속하는 OS Login 권한 없이 DB 터널을 사용할 수 있다. 운영 일정·예약 등 앱 데이터는 서버와 공유되므로 수정할 행을 확인하고 작업한다.

## 팀원 접속 순서

아래 대문자 값은 담당자가 전달한 값으로 바꾼다.

```sh
gcloud auth login
gcloud secrets versions access latest --project=PROJECT_ID --secret=PERSONAL_DB_SECRET
gcloud compute start-iap-tunnel VM_NAME 3306 --project=PROJECT_ID --zone=ZONE --local-host-port=127.0.0.1:13306
```

비밀 조회 명령의 출력은 본인의 DataGrip Password 칸에만 입력한다. 터널 명령을 실행한 터미널은 접속 중 유지한다.

| DataGrip 항목 | 입력값 |
|---|---|
| 데이터 소스 | MySQL |
| Host | `127.0.0.1` |
| Port | `13306` |
| Database | `barobom` |
| User | 전달받은 개인별 DB 사용자명 |
| Password | 본인 비밀에서 조회한 값 |
| SSH/SSL의 Use SSH tunnel | 해제. 터미널의 IAP 터널을 사용 |
| Driver properties의 sslMode | `REQUIRED` |

드라이버를 내려받고 Test Connection을 누른다. 로컬 13306이 이미 사용 중이면 터널 명령과 DataGrip의 포트를 함께 바꾼다.

권한 제거 시 담당자는 대상의 IAP·VM 조회·개인 비밀 접근 권한을 제거하고 MySQL 계정을 잠근다. 즉시 연결 종료가 필요하면 그 계정의 기존 DB 세션도 종료한다.

근거: [Google IAP TCP 접속](https://docs.cloud.google.com/iap/docs/using-tcp-forwarding), [DataGrip MySQL 설정](https://www.jetbrains.com/help/datagrip/mysql.html), [MySQL 테이블 권한](https://dev.mysql.com/doc/refman/8.4/en/grant.html).
