package com.barobom.backend.admin.patient;

import com.barobom.backend.auth.*;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.common.LikePatterns;
import com.barobom.backend.reservation.ReservationRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 플랫폼 관리자만 환자를 검색하고 환자 계정의 이용 정지·해제를 처리한다. */
@Service
public class PatientManagementService {
    private final UserAccountRepository accounts;
    private final ReservationRepository reservations;

    /** 환자·처리 관리자 계정과 예약 건수를 확인할 저장소를 연결한다. */
    public PatientManagementService(UserAccountRepository accounts, ReservationRepository reservations) {
        this.accounts = accounts; this.reservations = reservations;
    }

    /** 환자 이름 또는 이메일을 부분 검색하고 최근 가입 순으로 마스킹한 목록을 반환한다. */
    @Transactional(readOnly = true)
    public PatientManagementDtos.PatientPage list(AuthDtos.Account caller, String keyword, int page, int size) {
        // 1. 관리자 권한과 검색어·페이지 범위를 확인한다.
        requireAdmin(caller);
        String term = keyword == null ? "" : keyword.strip();
        if (term.length() > 254 || page < 0 || size < 1 || size > 50 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "검색어는 254자 이하, page는 0 이상, size는 1~50이어야 합니다. 너무 먼 페이지는 조회할 수 없습니다.");
        }
        // 2. 환자 역할 안에서만 검색한다. 이메일은 가입 때와 같이 소문자로 비교한다.
        var result = accounts.searchByRoleAndNameOrEmail(Role.PATIENT, LikePatterns.contains(term), LikePatterns.contains(term.toLowerCase(Locale.ROOT)),
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        // 3. 목록 환자들의 취소 제외 예약 수를 IN 집계 한 번으로 구한다.
        Map<UUID, Long> counts = new HashMap<>();
        var ids = result.getContent().stream().map(UserAccount::getId).toList();
        if (!ids.isEmpty()) for (Object[] row : reservations.countActiveByPatient(ids)) counts.put((UUID) row[0], ((Number) row[1]).longValue());
        // 4. 원본 연락처는 제외하고 검색 결과 전체 건수와 필요한 표 항목만 보낸다.
        return new PatientManagementDtos.PatientPage(result.getContent().stream()
                .map(account -> PatientManagementDtos.Item.from(account, counts.getOrDefault(account.getId(), 0L))).toList(),
                page, size, result.getTotalElements(), result.getTotalPages(), result.hasNext());
    }

    /** 실제 환자와 현재 관리자를 잠근 뒤 상태와 마지막 처리 기록을 함께 저장한다. */
    @Transactional
    public PatientManagementDtos.StatusResult changeStatus(AuthDtos.Account caller, UUID id, PatientManagementDtos.StatusChange input) {
        // 1. 같은 환자의 동시 정지·해제를 순서대로 처리하고 다른 역할 계정은 대상에서 제외한다.
        requireAdmin(caller);
        var patient = accounts.findForUpdate(id).filter(account -> account.getRole() == Role.PATIENT).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "PATIENT_NOT_FOUND", "환자 회원을 찾을 수 없습니다."));
        // 2. 로그인 이후 관리자 역할이 바뀐 경우에도 처리하지 않도록 현재 계정을 재확인한다.
        var administrator = accounts.findForReview(caller.id()).orElseThrow(this::accessDenied);
        if (administrator.getRole() != Role.SYSTEM_ADMIN) throw accessDenied();
        // 3. 목표 상태가 같으면 원래 기록을 유지하고 실제 변경일 때만 서버 처리자·시각을 기록한다.
        patient.changePatientStatus(input.status(), administrator.getId(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        accounts.saveAndFlush(patient);
        return PatientManagementDtos.StatusResult.from(patient);
    }

    /** 내부 호출에서도 현재 전달된 역할이 플랫폼 관리자인지 확인한다. */
    private void requireAdmin(AuthDtos.Account caller) { if (caller.role() != Role.SYSTEM_ADMIN) throw accessDenied(); }

    /** 관리자 권한이 없을 때 사용할 공개 오류를 만든다. */
    private ApiException accessDenied() { return new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "관리자만 환자 회원을 관리할 수 있습니다."); }
}
