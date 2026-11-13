package com.barobom.backend;

import static org.assertj.core.api.Assertions.assertThat;

import com.barobom.backend.hospital.*;
import jakarta.persistence.EntityManager;
import java.time.LocalTime;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** JVM 시간대가 달라도 진료 시각을 시간대 변환 없이 TIME 컬럼에 저장하는지 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class OperatingHoursTimeZoneIntegrationTest {
    private static final AtomicLong BUSINESS = new AtomicLong(4000000000L);
    @Autowired HospitalRepository hospitals;
    @Autowired HospitalOperatingHoursRepository schedules;
    @Autowired EntityManager entities;
    @Autowired JdbcTemplate jdbc;

    /** DB의 원래 시간과 JPA로 다시 읽은 시간이 입력과 같은지 세 환경에서 확인한다. */
    @ParameterizedTest @ValueSource(strings = {"UTC", "Asia/Seoul", "America/Los_Angeles"})
    void storesWallClockTimeRegardlessOfJvmZone(String zone) {
        TimeZone previous = TimeZone.getDefault();
        try {
            // 1. 컨테이너·한국 개발 PC·다른 지역 PC의 JVM 환경을 차례로 재현한다.
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            Hospital hospital = hospitals.saveAndFlush(Hospital.register(new HospitalInformation("가상 시간 검증 병원",
                    "INTERNAL_MEDICINE", Long.toString(BUSINESS.incrementAndGet()), "가상 주소", null, "020000000")));
            var hours = OperatingHours.openDay(LocalTime.of(0, 30), LocalTime.of(3, 0), LocalTime.of(1, 0), LocalTime.of(1, 30));
            schedules.saveAndFlush(HospitalOperatingHours.of(hospital.getId(), 1, hours));
            // 2. JPA 왕복만 확인하지 않고 MySQL의 실제 TIME 값도 직접 비교한다.
            var row = jdbc.queryForMap("select time_format(open_time,'%H:%i') as opening,time_format(close_time,'%H:%i') as closing,"
                    + "time_format(break_start,'%H:%i') as lunch_start,time_format(break_end,'%H:%i') as lunch_end"
                    + " from barobom.hospital_operating_hours where hospital_id=? and day_of_week=1", hospital.getId().toString());
            assertThat(row.get("opening")).isEqualTo("00:30"); assertThat(row.get("closing")).isEqualTo("03:00");
            assertThat(row.get("lunch_start")).isEqualTo("01:00"); assertThat(row.get("lunch_end")).isEqualTo("01:30");
            // 3. 저장된 시간을 다시 읽어도 시각이 바뀌지 않아야 한다.
            entities.clear();
            var loaded = schedules.findById(new WeeklyHoursId(hospital.getId(), 1)).orElseThrow().getHours();
            assertThat(loaded.getOpenTime()).isEqualTo(LocalTime.of(0, 30)); assertThat(loaded.getCloseTime()).isEqualTo(LocalTime.of(3, 0));
        } finally {
            // 다음 테스트와 로그 시각에 영향을 주지 않도록 JVM 기본값을 복원한다.
            TimeZone.setDefault(previous);
        }
    }
}
