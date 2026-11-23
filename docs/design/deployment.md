# GCP 개발 VM 배포

최종 대상은 Compute Engine VM 1대다. e2-small 공유 코어 / RAM 2 GiB, Debian 12, balanced 디스크 20 GiB에 Docker Compose로 Spring Boot·MySQL 8.4·Caddy를 함께 실행한다. Java와 DB의 메모리 여유를 위해 2 GiB를 사용한다. 관리형 DB·Cloud Run·GCS는 최종 구성에서 사용하지 않는다.

VM·디스크·공개 IPv4는 상시 과금된다. 사용자 제공 크레딧 잔액은 청구 API에서 확인한 수치가 아니다. 이 단일 VM 구성에는 DB 고가용성이나 검증된 백업 복원 체계가 없다.

## 네트워크와 HTTPS

전용 VPC에 80/443만 공개한다. SSH 22는 IAP 대역에서만 허용하고 OS Login으로 인증한다. DB 3306은 기본적으로 VM loopback에만 연결한다. 팀원 접속을 설정한 VM은 `DATABASE_BIND_ADDRESS`에 기본 내부 주소를 지정하고 IAP 대역만 방화벽에서 허용한다. 앱 18080은 VM loopback에만 바인딩한다. Caddy는 Docker 네트워크의 app:8080으로 전달한다. 팀원의 터널·개별 DB 계정 설정은 [DataGrip 접속 안내](database-access.md)를 따른다.

고정 공개 IP와 sslip.io 기반 개발 주소를 사용하며 Caddy가 공개 인증서를 발급·갱신한다. sslip.io는 개발용 외부 DNS 서비스이며 팀의 자체 도메인은 아니다. 자체 도메인은 DNS A 레코드를 고정 IP로 설정하고 APP_DOMAIN을 변경한다. 인증서 발급에는 DNS와 80/443 접근이 필요하다.

## 준비와 자동 배포

```sh
python3 scripts/gcp/bootstrap.py --project "$PROJECT_ID" --account "$DEPLOY_ACCOUNT"
```

bootstrap은 실행/배포 계정, 저장소 숫자 ID·신뢰 브랜치 제한 OIDC, 전용 VPC·방화벽·고정 주소·VM, GitHub development 환경을 만든다. VM startup은 Docker를 설치하고 실행 계정으로 Secret Manager 버전 1을 읽어 root 전용 0600 환경 파일에 저장한다. 비밀번호·키를 startup metadata에 넣지 않는다.

main push → 실제 MySQL 통합 빌드 → 운영 이미지 7개 검사 → 검증 JAR artifact → OIDC 단기 인증 → 이미지 등록 → digest 고정 → IAP SSH/SCP → Compose 활성화 → DB readiness → 외부 HTTPS 4개 경로 검사.

PR CI에는 GCP 권한이 없다. 작업 브랜치는 최신 main에서 분기하고 모든 PR의 병합 대상은 main으로 지정한다. CI 통과 후 main에 병합하면 자동 배포한다. 이전 검증용 release/dev는 배포 대상으로 사용하지 않으며 OIDC도 main 참조만 허용한다.

## 실행 구성

| 파일 | 역할 |
|---|---|
| deploy/vm/startup.sh | Docker 설치, 비밀값을 출력하지 않는 환경 준비 |
| deploy/vm/compose.yml | MySQL 영속 볼륨, 비루트 앱, Caddy, 메모리·로그 제한 |
| deploy/vm/activate.py | 이미지 저장소/digest 검증, Compose 적용, readiness 및 이전 앱 복구 시도 |
| scripts/gcp/deploy.py | 이미지 등록, IAP 전송, 활성화, 외부 HTTPS 검증 |

GitHub development 설정은 GCP_PROJECT_ID, GCP_REGION, GCP_ZONE, GCP_VM_NAME, GCP_API_BASE_URL, GCP_DEPLOY_SERVICE_ACCOUNT, GCP_WIF_PROVIDER다. 장기 서비스 계정 키는 저장하지 않는다. 실행 계정은 이미지·필요한 비밀 읽기, 배포 계정은 이미지 쓰기·IAP·OS Login 권한을 사용한다. SSH 키 만료는 10분이다.

DB 비밀번호·MySQL root 비밀번호·JWT 키는 최초 VM 준비 때 읽는다. 자동 회전은 없으며 DB 비밀번호·VM 환경·서비스 재시작을 함께 변경해야 한다. 앱 컨테이너에는 MySQL root 비밀번호를 주지 않는다.

## 확인과 복구

IAP SSH에서 `sudo docker compose --env-file /opt/barobom/private/runtime.env -f /opt/barobom/compose.yml ps`와 `logs --tail=100 app`으로 확인한다. config 원문·환경 inspect는 비밀이 있으므로 공유하지 않는다. 공유 로그는 키·입력값·내부 식별자를 제거한 이벤트만 남긴다. 로그는 컨테이너별 10 MiB·3개로 회전한다.

readiness는 DB 연결을 포함하며 상세 주소를 응답하지 않는다. 앱 활성화 실패 시 이전 이미지가 있으면 복구를 시도한다. 이 동작은 Flyway DB 변경을 되돌리지 않는다. MySQL 데이터와 인증서는 이름 있는 볼륨에 보관하며 `down -v`는 사용하지 않는다. 실제 환자 데이터 운영 준비나 백업 복원 완료를 의미하지 않는다.
