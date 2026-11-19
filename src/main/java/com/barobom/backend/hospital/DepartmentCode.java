package com.barobom.backend.hospital;

/** 병원 가입 검증과 공개 진료과 목록이 함께 사용하는 코드다. JSON과 DB에는 enum 이름을 문자열로 사용한다. */
public enum DepartmentCode {
    INTERNAL_MEDICINE("내과"),
    PEDIATRICS("소아청소년과"),
    ENT("이비인후과"),
    DERMATOLOGY("피부과"),
    ORTHOPEDICS("정형외과"),
    FAMILY_MEDICINE("가정의학과"),
    OPHTHALMOLOGY("안과"),
    DENTISTRY("치과"),
    NEUROLOGY("신경과"),
    UROLOGY("비뇨의학과");

    private final String displayName;

    /** 각 진료과 코드에 화면에서 보여줄 한글명을 연결한다. */
    DepartmentCode(String displayName) { this.displayName = displayName; }

    /** 프론트의 진료과 선택 목록에서 사용할 한글명을 반환한다. */
    public String getDisplayName() { return displayName; }
}
