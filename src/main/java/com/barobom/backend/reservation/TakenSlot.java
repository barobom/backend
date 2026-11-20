package com.barobom.backend.reservation;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/** 취소되지 않은 예약이 차지한 병원·날짜·시작 시각이다. 여러 병원의 칸을 한 번에 계산할 때만 쓰며 예약자 정보는 담지 않는다. */
public record TakenSlot(UUID hospitalId, LocalDate date, LocalTime startTime) { }
