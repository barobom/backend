# 인증 기반과 경계

공개 가입은 PATIENT만 생성한다. 요청에 role/hospitalId를 보내도 역할을 부여하지 않는다. 병원 관리자는 별도 승인 및 소속 병원 연결 기능을 구현한 후에 생성한다. 현재 병원 가입·예약·환자 관리 업무 API는 없다.

비밀번호는 UTF-8 8~72바이트, BCrypt cost 12로 저장한다. 이메일은 trim/lowercase 후 DB UNIQUE 제약으로 동시 중복 가입도 차단한다. 입력 오류에는 제출 값을 돌려주지 않으며 SQL 예외 원문 로그도 끈다.

JWT는 환경 변수로 전달한 최소 32바이트 난수 키로 HS256 서명한다. issuer=barobom-api, audience=barobom-client, 유효기간 900초다. 서명·issuer·audience·만료·필수 claims를 검증한다. PATIENT/HOSPITAL_ADMIN/SYSTEM_ADMIN 경로 정책을 분리하고 병원 서비스는 HospitalAccess.requireOwnHospital을 호출해야 한다. 이 guard는 미래 서비스의 자동 필터가 아니므로 새 병원 API에서 반드시 호출하고 테스트해야 한다.

현재는 access token만 발급한다. refresh token·즉시 폐기·계정 정지·병원 승인·이메일 인증·로그인 시도 제한은 미구현이다. 권한 변경은 기존 토큰이 만료될 때까지 지연될 수 있다. 실제 환자 정보를 받는 운영 서비스 준비가 완료되었다는 의미가 아니다.

웹 프론트는 Authorization: Bearer 헤더를 사용한다. 세션·쿠키 인증은 사용하지 않아 CSRF는 비활성화한다. CORS는 명시한 출처만 허용하며 운영 프론트 주소가 정해지면 CORS_ALLOWED_ORIGINS에 추가한다.
