package com.barobom.backend.hospital;

/** 새 병원 가입 신청에서 허용하는 진료과 코드다. JSON과 DB에는 enum 이름을 문자열로 사용한다. */
public enum DepartmentCode {
    INTERNAL_MEDICINE, // 내과
    PEDIATRICS, // 소아청소년과
    ENT, // 이비인후과
    DERMATOLOGY, // 피부과
    ORTHOPEDICS, // 정형외과
    FAMILY_MEDICINE, // 가정의학과
    OPHTHALMOLOGY, // 안과
    DENTISTRY, // 치과
    NEUROLOGY, // 신경과
    UROLOGY // 비뇨의학과
}
