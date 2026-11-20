package com.barobom.backend.admin.hospital;

import com.barobom.backend.hospital.*;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 관리자 병원 관리 화면에 필요한 공개 병원 정보와 상태 변경 요청·결과를 정의한다. */
public final class HospitalManagementDtos {
    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private HospitalManagementDtos() { }

    /** 병원 관리 표의 한 행이며 담당자 개인정보나 사업자 번호는 포함하지 않는다. */
    @Schema(name = "ManagedHospital")
    public record Item(UUID id, String hospitalName, String departmentCode, String address,
            @Schema(nullable = true) String addressDetail, String phoneNumber,
            @Schema(example = "3", description = "Asia/Seoul 오늘 날짜의 취소 제외 예약 수. 예약이 없으면 0") long todayReservationCount,
            HospitalStatus status) {
        /** 실제 병원의 최신 정보와 오늘 예약 수로 표 항목을 만든다. */
        public static Item from(Hospital hospital, long todayReservationCount) {
            var info = hospital.getInformation();
            return new Item(hospital.getId(), info.getName(), info.getDepartmentCode(), info.getAddress(),
                    info.getAddressDetail(), info.getPhoneNumber(), todayReservationCount, hospital.getStatus());
        }
    }

    /** 검색 조건에 맞는 전체 건수와 0부터 시작하는 페이지를 전달한다. */
    public record HospitalPage(List<Item> items, int page, int size, long totalElements, int totalPages, boolean hasNext) { }

    /** ACTIVE는 이용 정지 해제, SUSPENDED는 이용 정지 요청이다. */
    public record StatusChange(@NotNull HospitalStatus status) { }

    /** 마지막 상태 변경 결과만 전달하며 전체 이력 기능은 제공하지 않는다. */
    public record StatusResult(UUID id, HospitalStatus status,
            @Schema(nullable = true, description = "한 번도 정지·해제하지 않은 병원은 null") UUID statusChangedBy,
            @Schema(nullable = true) Instant statusChangedAt) {
        /** DB에 저장된 실제 상태와 서버 처리자·시각을 응답한다. */
        public static StatusResult from(Hospital hospital) {
            return new StatusResult(hospital.getId(), hospital.getStatus(), hospital.getStatusChangedBy(), hospital.getStatusChangedAt());
        }
    }
}
