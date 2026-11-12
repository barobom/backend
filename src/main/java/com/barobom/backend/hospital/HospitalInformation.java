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
    @Column(nullable = false, length = 255) private String address;
    @Column(name = "address_detail", length = 100) private String addressDetail;
    @Column(name = "phone_number", nullable = false, length = 20) private String phoneNumber;

    protected HospitalInformation() { }
    public HospitalInformation(String name, String departmentCode, String businessRegistrationNumber,
            String address, String addressDetail, String phoneNumber) {
        this.name = name;
        this.departmentCode = departmentCode;
        this.businessRegistrationNumber = businessRegistrationNumber;
        this.address = address;
        this.addressDetail = addressDetail;
        this.phoneNumber = phoneNumber;
    }
    public String getName() { return name; }
    public String getDepartmentCode() { return departmentCode; }
    public String getBusinessRegistrationNumber() { return businessRegistrationNumber; }
    public String getAddress() { return address; }
    public String getAddressDetail() { return addressDetail; }
    public String getPhoneNumber() { return phoneNumber; }
}
