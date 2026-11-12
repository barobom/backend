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

/** 별도로 소유한 임시 MySQL에서 원본 V2→V3 업그레이드와 기존 계정 보존을 검증한다. */
class MigrationUpgradeIntegrationTest {
    /** 외부 명령의 결과를 캡처하며 자격 증명과 원문 출력을 테스트 로그에 노출하지 않는다. */
    private record CommandResult(int status, String output) { }

    private CommandResult command(List<String> args, Map<String, String> environment) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(args).redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        if (!process.waitFor(180, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("격리 마이그레이션 DB 명령 시간 초과");
        }
        return new CommandResult(process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }
    @Test void upgradesOriginalV2WithoutChangingExistingAccount() throws Exception {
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

            Flyway.configure().dataSource(url, "barobom_upgrade", password).locations("classpath:db/migration")
                    .defaultSchema("barobom").load().migrate();

            assertThat(jdbc.queryForMap("select id,email,password_hash,name,role,hospital_id,created_at"
                    + " from barobom.user_accounts where id=?", id.toString())).isEqualTo(before);
            assertThat(jdbc.queryForObject("select count(*) from barobom.user_accounts", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForMap("select phone_number,terms_version,terms_agreed_at,privacy_version,privacy_agreed_at"
                    + " from barobom.user_accounts where id=?", id.toString()).values()).containsOnlyNulls();
            assertThat(jdbc.queryForObject("select count(*) from barobom.flyway_schema_history where success", Integer.class))
                    .isEqualTo(3);
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='barobom'"
                    + " and table_name in ('hospitals','hospital_signup_applications','hospital_application_hours','hospital_operating_hours')",
                    Integer.class)).isEqualTo(4);
        } finally {
            if (created) {
                assertThat(command(List.of("docker", "rm", "--force", container), Map.of()).status())
                        .as("직접 생성한 마이그레이션 DB 정리").isZero();
            }
        }
    }
}
