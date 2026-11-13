package com.barobom.backend.hospital;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** 신청 당시 정보와 승인된 병원 정보에 공통으로 사용하는 주소 기반 병원 정보다. */
@Embeddable
public class HospitalInformation {
    @Column(nullable = false, length = 100) private String name;
    @Column(name = "department_code", nullable = false, length = 30) private String departmentCode;
    @Column(name = "business_registration_number", nullable = false, length = 10, columnDefinition = "char(10)")
    private String businessRegistrationNumber;
    // 서버는 주소만 저장하고 좌표 변환은 프론트의 카카오맵에서 처리한다.
    @Column(nullable = false, length = 255) private String address;
    @Column(name = "address_detail", length = 100) private String addressDetail;
    @Column(name = "phone_number", nullable = false, length = 20) private String phoneNumber;

    /** JPA가 병원 정보 값을 복원할 때 사용하는 기본 생성자다. */
    protected HospitalInformation() { }
    /** 병원 기본 정보와 기본·상세 주소를 하나로 묶는다. */
    public HospitalInformation(String name, String departmentCode, String businessRegistrationNumber,
            String address, String addressDetail, String phoneNumber) {
        this.name = name;
        this.departmentCode = departmentCode;
        this.businessRegistrationNumber = businessRegistrationNumber;
        this.address = address;
        this.addressDetail = addressDetail;
        this.phoneNumber = phoneNumber;
    }
    /** 신청 당시 정보와 실제 병원 정보가 서로 영향을 주지 않도록 값을 복사한다. */
    public HospitalInformation copy() {
        return new HospitalInformation(name, departmentCode, businessRegistrationNumber, address, addressDetail, phoneNumber);
    }
    /** 병원명을 반환한다. */
    public String getName() { return name; }
    /** 주 진료과 코드를 반환한다. */
    public String getDepartmentCode() { return departmentCode; }
    /** 사업자등록번호를 반환한다. */
    public String getBusinessRegistrationNumber() { return businessRegistrationNumber; }
    /** 지도 주소 검색에 사용할 기본 주소를 반환한다. */
    public String getAddress() { return address; }
    /** 층·호수 등 화면 표시용 상세 주소를 반환한다. */
    public String getAddressDetail() { return addressDetail; }
    /** 병원 대표 전화번호를 반환한다. */
    public String getPhoneNumber() { return phoneNumber; }
}
