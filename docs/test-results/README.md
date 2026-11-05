# 실행별 검증 결과

로그 시각은 KST(+09:00), GitHub workflow 메타데이터는 UTC(Z)입니다. 비밀번호·토큰·임시 접속 주소는 기록 전에 제거했습니다. 원문 클라우드 로그는 보관하지 않고 허용한 기동 이벤트와 수치만 추출했습니다.

| 실행 ID | 목적·위치 | 실제 결과 | 정리·해석 |
|---|---|---|---|
| [FOUNDATION-MYSQL-20261105-R1](FOUNDATION-MYSQL-20261105-R1/execution.log) | 로컬 기반 / MySQL 8.4 | 2개 통과, 17.45초 | DB 종료 |
| [AUTH-MYSQL-20261105-R1](AUTH-MYSQL-20261105-R1/execution.log) | 로컬 인증·소속 병원 경계 / MySQL 8.4 | 12개 통과, 26.26초 | DB 종료 |
| [MYSQL-20261105-R1](MYSQL-20261105-R1/execution.log) | MySQL 전환 첫 실행 | 12개 실패, 34.68초 | DB 이름/catalog 불일치; DB 종료 |
| [MYSQL-20261105-R2](MYSQL-20261105-R2/execution.log) | MySQL 전환 재검증 | 12개 통과, 27.06초 | 설정 수정; DB 종료 |
| [API-CONTRACT-MYSQL-20261105-R1](API-CONTRACT-MYSQL-20261105-R1/execution.log) | 로컬 Swagger·오류·미구현 경로 확인 | 14개 통과, 30.66초 | DB 종료; Jackson deprecation 경고 |
| [CI-42037380442-1](CI-42037380442-1/execution.log) | 최종 GitHub Ubuntu 24.04 / MySQL | 14개 통과, 95.76초 | 임시 DB 종료 |
| [IMAGE-42037380442-1](IMAGE-42037380442-1/execution.log) | 최종 GitHub 운영 이미지 | 7개 통과, 20.18초 | DB·앱·네트워크 정리 |
| [VM-CD-20261105-R1](VM-CD-20261105-R1/summary.json) | GitHub OIDC/IAP → 실제 VM | 배포 성공, HTTPS 4개 경로 통과 | 실행 서버 유지 |
| [EXTERNAL-CONTRACT-20261105-R1](EXTERNAL-CONTRACT-20261105-R1/execution.log) | 외부 HTTPS / Swagger·인증·CORS·리다이렉트 | 6개 통과, 0.51초 | 레코드 생성 0개 |
| [VM-RUNTIME-20261105-R1](VM-RUNTIME-20261105-R1/execution.log) | 실제 VM / 서비스·DB·기동 로그 | 7개 통과, 23.94초 | MySQL 8.4.13, migration 2개, 계정 0개; 로컬 임시 SSH 키 제거 |
| [GCP-INITIAL-20261105-R1](GCP-INITIAL-20261105-R1/execution.log) | VM 확정 전 초기 배포 시도 | 이미지 빌드 단계 중단, 종료 코드 1 | 서버 생성 전 중단; 최종 VM 배포로 대체 |

실행별 소스 revision과 수치는 각 summary.json에 보존했습니다. 반복 검증은 서로 다른 실행이며 통과 개수를 합산하지 않습니다. VM 기동 18.266초는 로그에 기록된 1회 관측값이며 성능 보장이나 부하 테스트 결과가 아닙니다. 최근 최대 100줄에서 ERROR 0개를 관측했으며 전체 기간에 대한 보장은 아닙니다.

이전 DB 가정으로 실행한 자료는 별도 이력으로 보존하고 현재 MySQL 결과에서 제외했습니다. 중간 브랜치 갱신으로 취소된 CI는 최종 성공 판정에 포함하지 않습니다. MYSQL-CLOUD-CONNECTOR 및 MYSQL-IMAGE는 최종 VM/문서 변경 전 로컬 자료이며 최종 배포 근거는 CI/IMAGE-42037380442와 VM-CD입니다.
