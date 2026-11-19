package com.barobom.backend.hospital;

import io.swagger.v3.oas.annotations.media.Schema;

/** 공개 진료과 목록에서 가입 코드와 화면 표시명만 전달한다. */
public final class DepartmentDtos {
    /** 응답 DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private DepartmentDtos() { }

    /** 병원 가입 화면의 진료과 선택 항목 하나다. */
    @Schema(name = "DepartmentOption")
    public record Option(
            @Schema(description = "병원 가입 요청의 hospital.departmentCode에 보낼 코드", example = "INTERNAL_MEDICINE", requiredMode = Schema.RequiredMode.REQUIRED)
            DepartmentCode code,
            @Schema(description = "화면에 표시할 한글 진료과명", example = "내과", requiredMode = Schema.RequiredMode.REQUIRED)
            String name) {
        /** 가입 검증에 사용하는 enum에서 코드와 한글명을 함께 가져온다. */
        static Option from(DepartmentCode department) {
            return new Option(department, department.getDisplayName());
        }
    }
}
