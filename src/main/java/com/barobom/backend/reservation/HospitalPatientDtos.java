package com.barobom.backend.reservation;

import com.barobom.backend.auth.UserAccount;
import com.barobom.backend.common.ContactMasking;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 병원 담당자의 소속 환자 목록·이력 응답이다. 이 병원 예약에서 얻은 정보만 담고 연락처는 마스킹한다. */
public final class HospitalPatientDtos {
    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private HospitalPatientDtos() { }

    /** 이 병원에 예약한 적 있는 환자 한 명이다. */
    @Schema(name = "HospitalPatient")
    public record Item(UUID patientId, String name, @Schema(nullable = true, example = "010-****-0000") String maskedPhoneNumber,
            @Schema(description = "이 병원의 취소 제외 예약 수") long reservationCount,
            @Schema(description = "이 병원의 가장 최근 예약 시작 시각(취소 포함)", example = "2026-11-18T10:00:00+09:00") OffsetDateTime lastReservationAt,
            @JsonProperty("isFirstVisit") @Schema(description = "이 병원에서 진료 완료된 예약이 없으면 true") boolean firstVisit) {
        /** 계정과 이 병원 예약 통계로 항목을 만든다. */
        static Item from(UserAccount patient, long reservationCount, OffsetDateTime lastReservationAt, boolean firstVisit) {
            return new Item(patient.getId(), patient.getName(), ContactMasking.phone(patient.getPhoneNumber()),
                    reservationCount, lastReservationAt, firstVisit);
        }
    }

    /** 소속 환자 목록 페이지다. */
    @Schema(name = "HospitalPatientPage")
    public record Page(List<Item> items, int page, int size, long totalElements, int totalPages, boolean hasNext) { }

    /** 한 환자의 이 병원 예약·진료 이력 페이지다. 진료 메모를 포함한다. */
    @Schema(name = "HospitalPatientHistory")
    public record History(Item patient, List<HospitalReservationDtos.Item> items, int page, int size,
            long totalElements, int totalPages, boolean hasNext) { }
}
