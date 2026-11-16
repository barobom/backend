package com.barobom.backend.reservation;

import com.barobom.backend.auth.UserAccount;
import com.barobom.backend.auth.UserAccountRepository;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.common.LikePatterns;
import com.barobom.backend.security.AccountAuthenticationToken;
import com.barobom.backend.security.HospitalAccess;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 병원 담당자가 소속 병원에 예약한 적 있는 환자와 그 환자의 이 병원 이력만 조회하게 한다. 다른 병원 예약은 절대 포함하지 않는다. */
@Service
public class HospitalPatientService {
    private final HospitalAccess access;
    private final ReservationRepository reservations;
    private final UserAccountRepository accounts;
    private final HospitalReservationService hospitalReservations;

    /** 소속 확인·예약·계정 저장소와 병원 예약 항목 변환 기능을 연결한다. */
    public HospitalPatientService(HospitalAccess access, ReservationRepository reservations, UserAccountRepository accounts,
            HospitalReservationService hospitalReservations) {
        this.access = access; this.reservations = reservations; this.accounts = accounts; this.hospitalReservations = hospitalReservations;
    }

    /** 이름 부분 검색 결과를 최근 예약일 순으로 반환한다. 전체 회원 목록에는 접근할 수 없다. */
    @Transactional(readOnly = true)
    public HospitalPatientDtos.Page list(AccountAuthenticationToken authentication, String keyword, int page, int size) {
        UUID hospitalId = ownHospital(authentication);
        String term = keyword == null ? "" : keyword.strip();
        validatePage(term, page, size);
        // 1. 이 병원 예약에서 환자 ID만 페이지로 뽑는다(DISTINCT, 최근 예약일 순).
        var ids = reservations.findPatientIdsOfHospital(hospitalId, LikePatterns.contains(term), PageRequest.of(page, size));
        // 2. 계정과 이 병원 예약 통계를 IN 조회 한 번씩으로 붙인다.
        var items = items(hospitalId, ids.getContent());
        return new HospitalPatientDtos.Page(items, page, size, ids.getTotalElements(), ids.getTotalPages(), ids.hasNext());
    }

    /** 한 환자의 이 병원 예약·진료 이력을 최근 순으로 반환한다. 이 병원에 예약한 적 없는 환자는 404다. */
    @Transactional(readOnly = true)
    public HospitalPatientDtos.History history(AccountAuthenticationToken authentication, UUID patientId, int page, int size) {
        UUID hospitalId = ownHospital(authentication);
        validatePage("", page, size);
        if (!reservations.existsByHospitalIdAndPatientAccountId(hospitalId, patientId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PATIENT_NOT_FOUND", "우리 병원에 예약한 환자를 찾을 수 없습니다.");
        }
        var result = reservations.findByHospitalIdAndPatientAccountId(hospitalId, patientId, PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("reservationDate"), Sort.Order.desc("startTime"), Sort.Order.desc("id"))));
        return new HospitalPatientDtos.History(items(hospitalId, List.of(patientId)).get(0),
                hospitalReservations.items(hospitalId, result.getContent()), page, size,
                result.getTotalElements(), result.getTotalPages(), result.hasNext());
    }

    /** 환자 ID 순서를 유지하며 이름·마스킹 연락처·이 병원 예약 수·최근 예약·초진 여부를 붙인다. */
    private List<HospitalPatientDtos.Item> items(UUID hospitalId, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        Map<UUID, UserAccount> patients = accounts.findAllById(ids).stream().collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        Map<UUID, List<Object[]>> visits = reservations.findVisitsOfPatients(hospitalId, ids).stream()
                .collect(Collectors.groupingBy(row -> (UUID) row[0]));
        return ids.stream().map(id -> {
            var rows = visits.getOrDefault(id, List.of());
            long active = rows.stream().filter(row -> row[3] != ReservationStatus.CANCELLED).count();
            boolean firstVisit = rows.stream().noneMatch(row -> row[3] == ReservationStatus.COMPLETED);
            LocalDateTime last = rows.stream().map(row -> ((LocalDate) row[1]).atTime((LocalTime) row[2]))
                    .max(Comparator.naturalOrder()).orElseThrow();
            return HospitalPatientDtos.Item.from(patients.get(id), active, ReservationDtos.at(last.toLocalDate(), last.toLocalTime()), firstVisit);
        }).toList();
    }

    /** 검색어 길이와 페이지 범위를 확인한다. */
    private void validatePage(String term, int page, int size) {
        if (term.length() > 100 || page < 0 || size < 1 || size > 50 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "검색어는 100자 이하, page는 0 이상, size는 1~50이어야 합니다.");
        }
    }

    /** 인증 과정에서 DB로 확인한 소속 병원 ID를 반환한다. */
    private UUID ownHospital(AccountAuthenticationToken authentication) {
        UUID hospitalId = authentication.getAccount().hospitalId();
        access.requireOwnHospital(authentication, hospitalId);
        return hospitalId;
    }
}
