package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 별도로 소유한 임시 MySQL에서 원본 V2→최신(V9) 업그레이드와 기존 계정 보존을 검증한다. */
class MigrationUpgradeIntegrationTest {
    /** 외부 명령의 결과를 캡처하며 자격 증명과 원문 출력을 테스트 로그에 노출하지 않는다. */
    private record CommandResult(int status, String output) { }

    /** 환경 변수로 외부 명령을 실행하고 종료 코드와 출력을 반환한다. */
    private CommandResult command(List<String> args, Map<String, String> environment) throws Exception {
        // 1. 비밀번호를 명령 인자 대신 환경 변수로 전달한다.
        ProcessBuilder builder = new ProcessBuilder(args).redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        // 2. 제한 시간 안에 종료되지 않으면 프로세스를 강제로 정리한다.
        if (!process.waitFor(180, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("격리 마이그레이션 DB 명령 시간 초과");
        }
        // 3. 원문을 로그로 출력하지 않고 호출한 테스트에 결과만 전달한다.
        return new CommandResult(process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }
    /** 원본 V2의 계정이 최신 마이그레이션(V9) 적용 후에도 보존되는지 검증한다. */
    @Test void upgradesOriginalV2WithoutChangingExistingAccount() throws Exception {
        // 1. 다른 DB와 구분되는 테스트 전용 컨테이너와 임시 자격 증명을 만든다.
        String container = "barobom-migration-" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        String rootPassword = UUID.randomUUID().toString();
        boolean created = false;
        try {
            CommandResult start = command(List.of("docker", "run", "--detach", "--rm", "--name", container,
                    "--publish", "127.0.0.1::3306", "--env", "MYSQL_PASSWORD", "--env", "MYSQL_ROOT_PASSWORD",
                    "--env", "MYSQL_USER=barobom_upgrade", "--env", "MYSQL_DATABASE=barobom", "mysql:8.4"),
                    Map.of("MYSQL_PASSWORD", password, "MYSQL_ROOT_PASSWORD", rootPassword));
            assertThat(start.status()).as("격리 마이그레이션 DB 생성").isZero();
            created = true;
            // 2. 최대 60회 접속을 확인한 뒤 외부 접속 포트를 구한다.
            boolean ready = false;
            for (int attempt = 0; attempt < 60; attempt++) {
                CommandResult check = command(List.of("docker", "exec", "--env", "MYSQL_PWD", container,
                        "mysql", "--host=127.0.0.1", "--user=barobom_upgrade", "--database=barobom", "--execute=SELECT 1"),
                        Map.of("MYSQL_PWD", password));
                if (check.status() == 0) { ready = true; break; }
                Thread.sleep(1000);
            }
            assertThat(ready).as("격리 DB 준비").isTrue();
            CommandResult ports = command(List.of("docker", "port", container, "3306"), Map.of());
            assertThat(ports.status()).as("격리 DB 포트 확인").isZero();
            String mapping = ports.output().trim();
            String port = mapping.substring(mapping.lastIndexOf(':') + 1);
            String url = "jdbc:mysql://127.0.0.1:" + port + "/barobom?connectionTimeZone=UTC";
            // 3. 원본 V1·V2까지만 적용하고 기존 계정 한 건의 값을 보관한다.
            Flyway.configure().dataSource(url, "barobom_upgrade", password).locations("classpath:db/migration")
                    .defaultSchema("barobom").target("2").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "barobom_upgrade", password));
            assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("8.4.");
            UUID id = UUID.randomUUID();
            Timestamp createdAt = Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"));
            jdbc.update("insert into barobom.user_accounts (id,email,password_hash,name,role,created_at) values (?,?,?,?,?,?)",
                    id.toString(), "legacy@example.invalid", "test-only-placeholder", "기존 가상 환자", "PATIENT", createdAt);
            Map<String, Object> before = jdbc.queryForMap("select id,email,password_hash,name,role,hospital_id,created_at"
                    + " from barobom.user_accounts where id=?", id.toString());

            UUID administratorId = UUID.randomUUID();
            jdbc.update("insert into barobom.user_accounts (id,email,password_hash,name,role,created_at) values (?,?,?,?,?,?)",
                    administratorId.toString(), "operator@example.invalid", "test-only-placeholder", "기존 가상 관리자", "SYSTEM_ADMIN", createdAt);
            // 4. V3까지 운영하던 병원 한 건을 준비하고 V4 추가 후에도 기존 정보를 유지하는지 확인한다.
            Flyway.configure().dataSource(url, "barobom_upgrade", password).locations("classpath:db/migration")
                    .defaultSchema("barobom").target("3").load().migrate();
            UUID hospitalId = UUID.randomUUID();
            jdbc.update("insert into barobom.hospitals (id,name,department_code,business_registration_number,address,phone_number) values (?,?,?,?,?,?)",
                    hospitalId.toString(), "기존 가상 병원", "INTERNAL_MEDICINE", "9000000000", "가상 주소", "02-000-0000");
            UUID hospitalAdminId = UUID.randomUUID();
            jdbc.update("insert into barobom.user_accounts (id,email,password_hash,name,role,hospital_id,created_at) values (?,?,?,?,?,?,?)",
                    hospitalAdminId.toString(), "hospital@example.invalid", "test-only-placeholder", "기존 가상 담당자", "HOSPITAL_ADMIN", hospitalId.toString(), createdAt);
            // V4에서 이미 정지한 병원의 상태·처리 기록도 V5~V9가 바꾸면 안 된다.
            Flyway.configure().dataSource(url, "barobom_upgrade", password).locations("classpath:db/migration")
                    .defaultSchema("barobom").target("4").load().migrate();
            jdbc.update("update barobom.hospitals set status='SUSPENDED',status_changed_by=?,status_changed_at=? where id=?",
                    administratorId.toString(), createdAt, hospitalId.toString());
            var hospitalBefore = jdbc.queryForMap("select * from barobom.hospitals where id=?", hospitalId.toString());
            // V8까지 운영하던 예약 세 건(환자 취소·병원 취소·확정)을 준비해 V9가 취소 주체를 채우는지 확인한다.
            Flyway.configure().dataSource(url, "barobom_upgrade", password).locations("classpath:db/migration")
                    .defaultSchema("barobom").target("8").load().migrate();
            UUID patientCancelled = UUID.randomUUID(), hospitalCancelled = UUID.randomUUID(), confirmed = UUID.randomUUID();
            String insertReservation = "insert into barobom.reservations (id,hospital_id,patient_account_id,reservation_date,start_time,end_time,"
                    + "status,status_changed_by,status_changed_at,created_at,updated_at) values (?,?,?,'2026-01-02',?,?,?,?,?,?,?)";
            jdbc.update(insertReservation, patientCancelled.toString(), hospitalId.toString(), id.toString(), "10:00", "10:30",
                    "CANCELLED", id.toString(), createdAt, createdAt, createdAt);
            jdbc.update(insertReservation, hospitalCancelled.toString(), hospitalId.toString(), id.toString(), "10:30", "11:00",
                    "CANCELLED", hospitalAdminId.toString(), createdAt, createdAt, createdAt);
            jdbc.update(insertReservation, confirmed.toString(), hospitalId.toString(), id.toString(), "11:00", "11:30",
                    "CONFIRMED", null, null, createdAt, createdAt);
            Flyway.configure().dataSource(url, "barobom_upgrade", password).locations("classpath:db/migration")
                    .defaultSchema("barobom").load().migrate();

            assertThat(jdbc.queryForMap("select id,email,password_hash,name,role,hospital_id,created_at"
                    + " from barobom.user_accounts where id=?", id.toString())).isEqualTo(before);
            assertThat(jdbc.queryForObject("select count(*) from barobom.user_accounts", Integer.class)).isEqualTo(3);
            assertThat(jdbc.queryForMap("select phone_number,terms_version,terms_agreed_at,privacy_version,privacy_agreed_at"
                    + " from barobom.user_accounts where id=?", id.toString()).values()).containsOnlyNulls();
            assertThat(jdbc.queryForObject("select count(*) from barobom.flyway_schema_history where success", Integer.class))
                    .isEqualTo(9);
            // V6는 기존 행을 바꾸지 않고 비어 있는 임시 휴무 테이블만 추가한다.
            assertThat(jdbc.queryForObject("select count(*) from barobom.hospital_closures", Integer.class)).isZero();
            // V9는 취소 행만 처리자에 따라 PATIENT·HOSPITAL로 채우고 확정 예약은 NULL로 둔다. 다른 열은 바꾸지 않는다.
            assertThat(jdbc.queryForObject("select cancelled_by_role from barobom.reservations where id=?", String.class, patientCancelled.toString()))
                    .isEqualTo("PATIENT");
            assertThat(jdbc.queryForObject("select cancelled_by_role from barobom.reservations where id=?", String.class, hospitalCancelled.toString()))
                    .isEqualTo("HOSPITAL");
            assertThat(jdbc.queryForObject("select cancelled_by_role from barobom.reservations where id=?", String.class, confirmed.toString())).isNull();
            assertThat(jdbc.queryForObject("select count(*) from barobom.reservations where status='CANCELLED' and version=0", Integer.class)).isEqualTo(2);
            // V8은 좌표 컬럼만 추가한다. 기존 열은 그대로이고 기존 병원의 좌표는 NULL이다.
            var hospitalAfter = new java.util.HashMap<>(jdbc.queryForMap("select * from barobom.hospitals where id=?", hospitalId.toString()));
            assertThat(hospitalAfter.remove("latitude")).isNull();
            assertThat(hospitalAfter.remove("longitude")).isNull();
            assertThat(hospitalAfter).isEqualTo(hospitalBefore);
            assertThat(jdbc.queryForList("select status from barobom.user_accounts", String.class)).containsOnly("ACTIVE");
            assertThat(jdbc.queryForObject("select count(*) from barobom.user_accounts where status_changed_by is not null or status_changed_at is not null", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='barobom'"
                    + " and table_name in ('hospitals','hospital_signup_applications','hospital_application_hours','hospital_operating_hours')",
                    Integer.class)).isEqualTo(4);
        } finally {
            // 5. 성공·실패와 관계없이 이 테스트가 생성한 DB만 제거한다.
            if (created) {
                assertThat(command(List.of("docker", "rm", "--force", container), Map.of()).status())
                        .as("직접 생성한 마이그레이션 DB 정리").isZero();
            }
        }
    }
}
