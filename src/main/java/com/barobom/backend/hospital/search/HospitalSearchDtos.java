package com.barobom.backend.hospital.search;

import com.barobom.backend.hospital.Hospital;
import com.barobom.backend.hospital.HospitalInformation;
import com.barobom.backend.hospital.schedule.HospitalScheduleDtos;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 환자의 병원 탐색 목록·상세 응답만 정의한다. 사업자등록번호·상태 처리자 등 관리 정보와 엔티티는 노출하지 않는다. */
public final class HospitalSearchDtos {
    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private HospitalSearchDtos() { }

    /** 기준 위치에서의 거리와 도보 시간이다. 기준 위치나 병원 좌표가 없으면 둘 다 null이다. */
    record Distance(Integer meters, Integer walkMinutes) {
        static final Distance NONE = new Distance(null, null);
    }

    /** 지금 진료 중인지와 오늘부터 14일 안의 가장 빠른 예약 가능 칸이다. */
    record Openness(boolean openNow, OffsetDateTime earliestAvailableAt) { }

    /** 지도 목록의 병원 한 곳이다. */
    @Schema(name = "HospitalSearchItem")
    public record Item(UUID id, String name,
            @Schema(example = "INTERNAL_MEDICINE", description = "GET /api/v1/departments의 code") String departmentCode,
            String address, @Schema(nullable = true) String addressDetail, String phoneNumber,
            @Schema(example = "37.4765") double latitude, @Schema(example = "126.9816") double longitude,
            @Schema(nullable = true, example = "350", description = "centerLat·centerLng에서의 직선 거리(m). 기준 위치가 없으면 null") Integer distanceMeters,
            @Schema(nullable = true, example = "6", description = "distanceMeters ÷ 67m를 올림한 도보 분. 기준 위치가 없으면 null") Integer walkMinutes,
            @Schema(description = "Asia/Seoul 현재 시각이 진료 시간 안이고 점심·정기 휴무·임시 휴무가 아니면 true") boolean isOpenNow,
            @Schema(nullable = true, example = "2026-11-20T15:00:00+09:00", description = "오늘부터 14일 안에서 가장 빠른 예약 가능 칸. 없으면 null") OffsetDateTime earliestAvailableAt) {
        /** 좌표가 있는 병원과 계산한 거리·진료 상태로 항목을 만든다. */
        static Item from(Hospital hospital, Distance distance, Openness openness) {
            HospitalInformation info = hospital.getInformation();
            return new Item(hospital.getId(), info.getName(), info.getDepartmentCode(), info.getAddress(), info.getAddressDetail(),
                    info.getPhoneNumber(), info.getLatitude().doubleValue(), info.getLongitude().doubleValue(),
                    distance.meters(), distance.walkMinutes(), openness.openNow(), openness.earliestAvailableAt());
        }
    }

    /** 다음 조회 위치다. 커서는 해석하지 말고 그대로 다시 보낸다. */
    @Schema(name = "HospitalSearchPageInfo")
    public record PageInfo(@Schema(nullable = true, description = "다음 페이지 커서. 마지막 페이지면 null") String nextCursor, boolean hasNext) { }

    /** 지도 범위 탐색 결과 한 페이지다. */
    @Schema(name = "HospitalSearchPage")
    public record Page(List<Item> items, PageInfo pageInfo) { }

    /** 병원 상세다. 예약 화면 진입 전에 보여줄 기본 정보와 요일별 운영 일정을 담는다. */
    @Schema(name = "HospitalDetail")
    public record Detail(UUID id, String name,
            @Schema(example = "INTERNAL_MEDICINE") String departmentCode,
            String address, @Schema(nullable = true) String addressDetail, String phoneNumber,
            @Schema(nullable = true, description = "좌표 등록 전 병원은 null") Double latitude,
            @Schema(nullable = true, description = "좌표 등록 전 병원은 null") Double longitude,
            @Schema(nullable = true, description = "centerLat·centerLng를 보낸 경우의 직선 거리(m)") Integer distanceMeters,
            @Schema(nullable = true, description = "distanceMeters ÷ 67m 올림") Integer walkMinutes,
            @Schema(example = "Asia/Seoul") String timezone,
            @Schema(example = "30", description = "예약 칸 길이(분)") int slotMinutes,
            @Schema(description = "Asia/Seoul 현재 시각이 진료 시간 안이고 점심·정기 휴무·임시 휴무가 아니면 true") boolean isOpenNow,
            @Schema(nullable = true, example = "2026-11-20T15:00:00+09:00", description = "오늘부터 14일 안에서 가장 빠른 예약 가능 칸. 없으면 null") OffsetDateTime earliestAvailableAt,
            @Schema(description = "월요일(1)부터 일요일(7)까지 7개") List<HospitalScheduleDtos.Day> weekly) {
        /** 병원·거리·진료 상태·요일 일정으로 상세를 만든다. */
        static Detail from(Hospital hospital, Distance distance, Openness openness, List<HospitalScheduleDtos.Day> weekly) {
            HospitalInformation info = hospital.getInformation();
            return new Detail(hospital.getId(), info.getName(), info.getDepartmentCode(), info.getAddress(), info.getAddressDetail(),
                    info.getPhoneNumber(), info.getLatitude() == null ? null : info.getLatitude().doubleValue(),
                    info.getLongitude() == null ? null : info.getLongitude().doubleValue(), distance.meters(), distance.walkMinutes(),
                    "Asia/Seoul", HospitalScheduleDtos.SLOT_MINUTES, openness.openNow(), openness.earliestAvailableAt(), weekly);
        }
    }
}
