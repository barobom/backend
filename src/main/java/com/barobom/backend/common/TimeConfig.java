package com.barobom.backend.common;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 업무 날짜 경계(Asia/Seoul)와 현재 시각을 한 곳에서 제공한다. 테스트는 Clock 빈을 바꿔 기준 시각을 고정할 수 있다. */
@Configuration
public class TimeConfig {
    /** 진료 날짜·월 경계를 계산하는 병원 기준 시간대다. 저장 시각은 계속 UTC Instant를 사용한다. */
    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 서비스가 현재 시각을 읽을 때 사용하는 UTC 시계다. */
    @Bean
    public Clock clock() { return Clock.systemUTC(); }
}
