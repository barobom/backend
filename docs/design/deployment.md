# GCP 개발 배포

Cloud Run은 Java 17 비루트 컨테이너, 1 vCPU / 768 MiB, 최소 0·최대 1 인스턴스, 동시성 20으로 실행한다. 기본 HTTPS 도메인을 사용한다.

Cloud SQL은 MySQL 8.4, Enterprise db-f1-micro, 단일 존, SSD 10 GiB, 백업 보관 3개, 삭제 보호를 사용하며 자동 용량 증가는 끈다. Cloud Run이 0개여도 DB와 저장 공간은 과금된다. 크레딧 잔액은 사용자가 알려준 값이며 청구 API에서 확인한 수치는 아니다. DB 고가용성·복원 훈련은 검증하지 않았다.

Artifact Registry에 이미지를 보관하고 배포는 digest로 고정한다. GCS와 서비스 계정 키 파일은 사용하지 않는다. DB 주소·비밀번호·JWT 키는 Secret Manager에서 버전 1로 주입한다. 회전할 때 각 비밀의 배포 버전을 명시적으로 바꿔야 한다.

## 준비와 배포

```sh
python3 scripts/gcp/bootstrap.py --project "$PROJECT_ID" --account "$DEPLOY_ACCOUNT"
# 비공개 환경에 GCP_PROJECT_ID, GCP_REGION, GCP_RUNTIME_SERVICE_ACCOUNT 설정
python3 scripts/gcp/deploy.py --account "$DEPLOY_ACCOUNT" --public
```

bootstrap은 실행/배포 계정과 비밀별 접근 권한, 저장소 숫자 ID 및 신뢰 브랜치가 제한된 Workload Identity Federation, GitHub development 환경을 구성한다. DB가 생성 중이면 준비 완료 후 다시 실행한다. DB 사용자 비밀번호는 Secret Manager에서 읽고 CLI 인자나 로그로 전달하지 않는다. 앱 SQL 계정은 개발 DB 초기화 DDL에도 사용한다. 운영 전에는 마이그레이션 계정과 런타임 SQL 권한을 분리해야 한다.

최초 공개 HTTPS 설정은 소유자 권한의 `--public` 배포로 적용한다. CD 계정에는 공개 IAM 정책 변경 권한을 주지 않는다.

## 자동 배포 흐름

`main` 또는 `release/dev` push → 실제 MySQL 통합 빌드 → 운영 이미지 7개 검사 → 검증한 JAR artifact → OIDC 단기 인증 → 이미지 등록 → digest 고정 Cloud Run 배포 → HTTPS 4개 경로 확인.

검증 실패 시 deploy job은 실행되지 않는다. feature/PR CI에는 GCP 권한이 없다. 최초 개발 환경은 main을 직접 변경하지 않고 release/dev 통합 브랜치로 검증한다. 기능 PR은 순서대로 검토할 수 있도록 열린 상태로 유지한다. release/dev push도 배포하므로 해당 브랜치의 쓰기 권한은 신뢰한 팀원에게만 부여한다.

GitHub development 환경의 비공개 설정은 GCP_PROJECT_ID, GCP_REGION, GCP_RUNTIME_SERVICE_ACCOUNT, GCP_DEPLOY_SERVICE_ACCOUNT, GCP_WIF_PROVIDER다. 원문을 문서·로그에 게시하지 않는다.

## 상태·변경·복구

readiness는 DB 연결을 포함하고 상세 주소를 응답하지 않는다. liveness는 프로세스 상태만 검사한다. startup probe가 readiness를 통과해야 리비전이 준비된다. 종료 시 graceful shutdown을 사용한다. 프론트 주소가 정해지면 deploy.py의 CORS_ALLOWED_ORIGINS를 변경한다.

로그는 인증된 GCP Console에서 확인한다. 외부 공유 시 허용한 이벤트만 추출하고 토큰·입력값·내부 리소스 식별자는 제거한다. SQL과 바인딩 값은 기록하지 않는다.

자동 rollback은 구현하지 않았다. 새 리비전 준비 실패 시 기존 준비된 리비전과 트래픽을 확인하고 이전 digest 또는 리비전으로 복구한다. 이미지 rollback은 Flyway 마이그레이션을 되돌리지 않는다. 파괴적 스키마 변경에는 별도 점진적 변경과 복구 계획이 필요하다.
