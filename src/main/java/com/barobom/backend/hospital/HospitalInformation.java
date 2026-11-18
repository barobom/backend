package com.barobom.backend.hospital;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** 신청 당시 정보와 승인된 병원 정보에 공통으로 사용하는 주소·좌표 기반 병원 정보다. */
@Embeddable
public class HospitalInformation {
    /** 좌표 소수 자릿수다. 약 1cm 단위이며 DECIMAL(10,7)과 같다. */
    public static final int COORDINATE_SCALE = 7;

    @Column(nullable = false, length = 100) private String name;
    @Column(name = "department_code", nullable = false, length = 30) private String departmentCode;
    @Column(name = "business_registration_number", nullable = false, length = 10, columnDefinition = "char(10)")
    private String businessRegistrationNumber;
    // 주소→좌표 변환은 프론트의 카카오맵에서 처리하고 서버는 받은 좌표를 저장만 한다.
    @Column(nullable = false, length = 255) private String address;
    @Column(name = "address_detail", length = 100) private String addressDetail;
    @Column(name = "phone_number", nullable = false, length = 20) private String phoneNumber;
    // V8 이전에 저장된 병원은 좌표가 없다. 위도·경도는 둘 다 있거나 둘 다 NULL이다.
    @Column(precision = 10, scale = COORDINATE_SCALE) private BigDecimal latitude;
    @Column(precision = 10, scale = COORDINATE_SCALE) private BigDecimal longitude;

    /** JPA가 병원 정보 값을 복원할 때 사용하는 기본 생성자다. */
    protected HospitalInformation() { }
    /** 좌표 없이 병원 기본 정보와 기본·상세 주소를 묶는다. 지도 탐색에는 나오지 않는다. */
    public HospitalInformation(String name, String departmentCode, String businessRegistrationNumber,
            String address, String addressDetail, String phoneNumber) {
        this(name, departmentCode, businessRegistrationNumber, address, addressDetail, phoneNumber, null, null);
    }
    /** 병원 기본 정보·주소와 WGS84 좌표를 묶는다. 좌표는 소수 7자리로 반올림한다. */
    public HospitalInformation(String name, String departmentCode, String businessRegistrationNumber,
            String address, String addressDetail, String phoneNumber, BigDecimal latitude, BigDecimal longitude) {
        if ((latitude == null) != (longitude == null)) throw new IllegalArgumentException("위도와 경도는 함께 있어야 합니다.");
        this.name = name;
        this.departmentCode = departmentCode;
        this.businessRegistrationNumber = businessRegistrationNumber;
        this.address = address;
        this.addressDetail = addressDetail;
        this.phoneNumber = phoneNumber;
        this.latitude = latitude == null ? null : latitude.setScale(COORDINATE_SCALE, RoundingMode.HALF_UP);
        this.longitude = longitude == null ? null : longitude.setScale(COORDINATE_SCALE, RoundingMode.HALF_UP);
    }
    /** 신청 당시 정보와 실제 병원 정보가 서로 영향을 주지 않도록 좌표까지 값을 복사한다. */
    public HospitalInformation copy() {
        return new HospitalInformation(name, departmentCode, businessRegistrationNumber, address, addressDetail, phoneNumber,
                latitude, longitude);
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
    /** WGS84 위도를 반환하며 좌표가 없으면 null이다. */
    public BigDecimal getLatitude() { return latitude; }
    /** WGS84 경도를 반환하며 좌표가 없으면 null이다. */
    public BigDecimal getLongitude() { return longitude; }
    /** 지도 탐색에 노출할 수 있도록 좌표가 있는지 반환한다. */
    public boolean hasCoordinates() { return latitude != null && longitude != null; }
}
