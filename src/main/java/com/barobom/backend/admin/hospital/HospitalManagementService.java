package com.barobom.backend.admin.hospital;

import com.barobom.backend.auth.*;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.hospital.HospitalRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 승인된 실제 병원을 검색하고 관리자만 병원 이용 정지·해제를 처리한다. */
@Service
public class HospitalManagementService {
    private final HospitalRepository hospitals;
    private final UserAccountRepository accounts;

    /** 실제 병원과 처리 관리자 계정 조회 기능을 연결한다. */
    public HospitalManagementService(HospitalRepository hospitals, UserAccountRepository accounts) {
        this.hospitals = hospitals; this.accounts = accounts;
    }

    /** 병원명 부분 검색 결과를 이름·ID 순으로 반환하며 검색어가 없으면 전체를 조회한다. */
    @Transactional(readOnly = true)
    public HospitalManagementDtos.HospitalPage list(AuthDtos.Account caller, String keyword, int page, int size) {
        // 1. 관리자 권한과 검색·페이지 입력을 확인한다.
        requireAdmin(caller);
        String term = keyword == null ? "" : keyword.strip();
        if (term.length() > 100 || page < 0 || size < 1 || size > 50 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "검색어는 100자 이하, page는 0 이상, size는 1~50이어야 합니다. 너무 먼 페이지는 조회할 수 없습니다.");
        }
        // 2. Spring Data의 부분 검색을 사용해 %·_도 검색어 자체로 취급한다.
        var result = hospitals.findByInformationNameContaining(term, PageRequest.of(page, size,
                Sort.by(Sort.Order.asc("information.name"), Sort.Order.asc("id"))));
        // 3. 엔티티나 담당자 정보 대신 화면에 필요한 항목과 검색 결과 건수만 전달한다.
        return new HospitalManagementDtos.HospitalPage(result.getContent().stream().map(HospitalManagementDtos.Item::from).toList(),
                page, size, result.getTotalElements(), result.getTotalPages(), result.hasNext());
    }

    /** 병원 행을 잠그고 마지막 처리자·시각과 이용 상태를 한 번에 저장한다. */
    @Transactional
    public HospitalManagementDtos.StatusResult changeStatus(AuthDtos.Account caller, UUID id, HospitalManagementDtos.StatusChange input) {
        // 1. 같은 병원의 동시 정지·해제는 잠금 획득 순서대로 현재 상태를 읽는다.
        requireAdmin(caller);
        var hospital = hospitals.findForStatusChange(id).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "HOSPITAL_NOT_FOUND", "병원을 찾을 수 없습니다."));
        // 2. 로그인 이후 관리자 권한이 바뀌었어도 처리하지 않도록 현재 계정을 잠그고 재확인한다.
        var administrator = accounts.findForReview(caller.id()).orElseThrow(this::accessDenied);
        if (administrator.getRole() != Role.SYSTEM_ADMIN) throw accessDenied();
        // 3. 같은 상태의 재요청은 기록을 덮어쓰지 않는다. 변경 시각·처리자는 서버가 결정한다.
        hospital.changeStatus(input.status(), administrator.getId(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        hospitals.saveAndFlush(hospital);
        return HospitalManagementDtos.StatusResult.from(hospital);
    }

    /** 내부 호출에서도 플랫폼 관리자만 이용할 수 있도록 역할을 확인한다. */
    private void requireAdmin(AuthDtos.Account caller) { if (caller.role() != Role.SYSTEM_ADMIN) throw accessDenied(); }

    /** 관리자 권한이 없을 때 사용할 공통 오류를 만든다. */
    private ApiException accessDenied() { return new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "관리자만 병원을 관리할 수 있습니다."); }
}
