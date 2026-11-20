package com.barobom.backend.reservation;

import com.barobom.backend.auth.UserAccount;
import com.barobom.backend.auth.UserAccountRepository;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.hospital.HospitalOperatingHoursRepository;
import com.barobom.backend.hospital.HospitalRepository;
import com.barobom.backend.hospital.HospitalStatus;
import com.barobom.backend.hospital.schedule.HospitalClosure;
import com.barobom.backend.hospital.schedule.HospitalClosureRepository;
import com.barobom.backend.security.AccountAuthenticationToken;
import com.barobom.backend.security.HospitalAccess;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 병원 담당자가 소속 병원의 예약 조회·상세·예약 가능 시간·일정 변경·취소·진료 상태를 관리한다. 병원 ID는 인증 정보에서만 얻는다. */
@Service
public class HospitalReservationService {
    private final HospitalAccess access;
    private final ReservationRepository reservations;
    private final UserAccountRepository accounts;
    private final HospitalOperatingHoursRepository operatingHours;
    private final HospitalClosureRepository closures;
    private final ReservationSlots slots;
    private final HospitalRepository hospitals;
    private final ReservationRules rules;
    private final ReservationChanges changes;

    /** 소속 확인·병원 잠금·예약·계정·일정 저장소와 기준 시각·공통 규칙·공통 변경 처리를 연결한다. */
    public HospitalReservationService(HospitalAccess access, ReservationRepository reservations, UserAccountRepository accounts,
            HospitalOperatingHoursRepository operatingHours, HospitalClosureRepository closures, ReservationSlots slots,
            HospitalRepository hospitals, ReservationRules rules, ReservationChanges changes) {
        this.access = access; this.reservations = reservations; this.accounts = accounts;
        this.operatingHours = operatingHours; this.closures = closures; this.slots = slots;
        this.hospitals = hospitals; this.rules = rules; this.changes = changes;
    }

    /** 하루 예약을 시간순으로 반환한다. 요약은 상태 필터와 무관하게 그날 전체 기준이다. */
    @Transactional(readOnly = true)
    public HospitalReservationDtos.Day day(AccountAuthenticationToken authentication, LocalDate date, ReservationStatus status) {
        UUID hospitalId = ownHospital(authentication);
        var all = reservations.findByHospitalIdAndReservationDateOrderByStartTimeAscCreatedAtAsc(hospitalId, date);
        // 1. 상단 카드: 취소 아닌 건수, 그중 일정 변경 건수, 취소 건수.
        long total = all.stream().filter(r -> r.getStatus() != ReservationStatus.CANCELLED).count();
        long rescheduled = all.stream().filter(r -> r.getStatus() != ReservationStatus.CANCELLED && r.getPreviousDate() != null).count();
        long cancelled = all.size() - total;
        // 2. 필터한 예약의 환자 계정과 초진 여부를 IN 조회 한 번씩으로 구한다.
        var shown = all.stream().filter(r -> status == null || r.getStatus() == status).toList();
        return new HospitalReservationDtos.Day(date, "Asia/Seoul", new HospitalReservationDtos.Summary(total, rescheduled, cancelled),
                items(hospitalId, shown));
    }

    /** 소속 병원의 예약 하나를 하루 목록과 같은 형식으로 조회한다. 없거나 다른 병원 예약이면 404다. */
    @Transactional(readOnly = true)
    public HospitalReservationDtos.Item detail(AccountAuthenticationToken authentication, UUID reservationId) {
        UUID hospitalId = ownHospital(authentication);
        var reservation = reservations.findByIdAndHospitalId(reservationId, hospitalId).orElseThrow(this::reservationNotFound);
        return items(hospitalId, List.of(reservation)).get(0);
    }

    /**
     * 소속 병원의 날짜별 예약 가능 칸을 환자용과 같은 계산·응답 형식으로 반환한다. 일정 변경 화면에서 사용한다.
     * excludeReservationId의 현재 칸은 빈 칸으로 계산하며, 다른 병원 예약 ID면 404다.
     */
    @Transactional(readOnly = true)
    public ReservationDtos.Availability availability(AccountAuthenticationToken authentication, LocalDate date, UUID excludeReservationId) {
        UUID hospitalId = ownHospital(authentication);
        if (excludeReservationId != null && !reservations.existsByIdAndHospitalId(excludeReservationId, hospitalId)) throw reservationNotFound();
        return ReservationDtos.Availability.from(hospitalId, slots.day(hospitalId, date, excludeReservationId));
    }

    /** 내원·진료 완료·미내원 처리다. 같은 상태 재요청은 기존 기록 그대로 반환하고, 허용되지 않은 전이는 409다. */
    @Transactional
    public HospitalReservationDtos.Item changeStatus(AccountAuthenticationToken authentication, UUID reservationId,
            HospitalReservationDtos.StatusChange input) {
        // 1. 소속 병원의 예약만 잠가 조회한다. 다른 병원의 예약은 존재 여부를 숨기고 404다.
        UUID hospitalId = ownHospital(authentication);
        var reservation = lockOwn(hospitalId, reservationId);
        // 2. 상태 API로 확정·취소를 요청할 수 없다. 취소는 전용 API를 사용하고 같은 진료 상태 재요청은 유지한다.
        if (input.status() == ReservationStatus.CONFIRMED || input.status() == ReservationStatus.CANCELLED) requireTransition(reservation, input.status());
        if (reservation.getStatus() == input.status()) return items(hospitalId, List.of(reservation)).get(0);
        rules.requireVersion(reservation, input.expectedVersion());
        // 3. CONFIRMED → CHECKED_IN, CHECKED_IN → COMPLETED(메모 필수), 진료 시각이 지난 CONFIRMED → NO_SHOW만 허용한다.
        requireTransition(reservation, input.status());
        if (input.status() == ReservationStatus.COMPLETED && input.memo() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "진료 완료에는 진료 메모가 필요합니다.");
        }
        if (input.status() != ReservationStatus.COMPLETED && input.memo() != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "진료 메모는 진료 완료 때만 기록합니다.");
        }
        reservation.changeStatus(input.status(), authentication.getAccount().id(), input.memo(),
                slots.now().toInstant().truncatedTo(ChronoUnit.MICROS));
        reservations.saveAndFlush(reservation);
        return items(hospitalId, List.of(reservation)).get(0);
    }

    /** 소속 병원의 진료 전 확정 예약을 새 칸으로 옮기고 직전 일정과 담당자를 기록한다. */
    @Transactional
    public HospitalReservationDtos.Item reschedule(AccountAuthenticationToken authentication, UUID reservationId,
            ReservationDtos.Reschedule input) {
        // 1. 로그인 소속을 확인하고 병원 → 소속 예약 순서로 잠가 환자 예약·휴무 변경과 순서를 맞춘다.
        UUID hospitalId = lockOwnHospital(authentication);
        var reservation = lockOwn(hospitalId, reservationId);
        // 2. 버전·상태·새 칸 검사와 저장은 환자와 같은 공통 처리로 한다. 처리 계정은 로그인 담당자다.
        changes.reschedule(reservation, input, authentication.getAccount().id());
        return items(hospitalId, List.of(reservation)).get(0);
    }

    /** 소속 병원의 진료 전 확정 예약을 취소한다. 이미 취소됐다면 처음 취소 기록을 그대로 반환한다. */
    @Transactional
    public HospitalReservationDtos.Item cancel(AccountAuthenticationToken authentication, UUID reservationId, ReservationDtos.Cancel input) {
        // 1. 병원과 소속 예약을 순서대로 잠근다. 다른 병원 예약은 취소 여부도 공개하지 않는다.
        UUID hospitalId = lockOwnHospital(authentication);
        var reservation = lockOwn(hospitalId, reservationId);
        // 2. 중복 취소는 기존 결과를 유지하고, 새 취소는 담당자와 병원 취소 주체를 기록한다.
        changes.cancel(reservation, input, authentication.getAccount().id(), ReservationActor.HOSPITAL);
        return items(hospitalId, List.of(reservation)).get(0);
    }

    /** 월의 모든 날짜에 취소 제외 건수·취소 건수·휴무 여부를 넣어 반환한다. */
    @Transactional(readOnly = true)
    public HospitalReservationDtos.Calendar calendar(AccountAuthenticationToken authentication, String month) {
        UUID hospitalId = ownHospital(authentication);
        YearMonth yearMonth;
        try {
            yearMonth = month != null && month.matches("^\\d{4}-(0[1-9]|1[0-2])$") ? YearMonth.parse(month) : null;
        } catch (DateTimeParseException invalid) {
            yearMonth = null;
        }
        if (yearMonth == null) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "month는 YYYY-MM 형식이어야 합니다.");
        LocalDate from = yearMonth.atDay(1), to = yearMonth.atEndOfMonth();
        // 1. 날짜별 건수는 GROUP BY 한 번, 휴무는 요일 일정과 기간 휴무 조회 한 번씩으로 구한다.
        Map<LocalDate, long[]> counts = new HashMap<>();
        for (Object[] row : reservations.countByDate(hospitalId, from, to)) {
            counts.put((LocalDate) row[0], new long[] {((Number) row[1]).longValue(), ((Number) row[2]).longValue()});
        }
        Set<Integer> weeklyClosed = operatingHours.findByIdOwnerIdOrderByIdDayOfWeekAsc(hospitalId).stream()
                .filter(it -> it.getHours().isClosed()).map(it -> it.getId().getDayOfWeek()).collect(Collectors.toSet());
        Set<LocalDate> temporary = closures.findByHospitalIdAndClosureDateBetweenOrderByClosureDateAsc(hospitalId, from, to).stream()
                .map(HospitalClosure::getClosureDate).collect(Collectors.toSet());
        var days = new ArrayList<HospitalReservationDtos.CalendarDay>();
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            long[] count = counts.getOrDefault(date, new long[2]);
            days.add(new HospitalReservationDtos.CalendarDay(date, count[0], count[1],
                    weeklyClosed.contains(date.getDayOfWeek().getValue()) || temporary.contains(date)));
        }
        return new HospitalReservationDtos.Calendar(yearMonth.toString(), "Asia/Seoul", days);
    }

    /** 허용된 상태 전이인지 확인한다. */
    private void requireTransition(Reservation reservation, ReservationStatus next) {
        boolean started = !reservation.getReservationDate().atTime(reservation.getStartTime()).isAfter(slots.now().toLocalDateTime());
        boolean allowed = switch (next) {
            case CHECKED_IN -> reservation.getStatus() == ReservationStatus.CONFIRMED;
            case COMPLETED -> reservation.getStatus() == ReservationStatus.CHECKED_IN;
            case NO_SHOW -> reservation.getStatus() == ReservationStatus.CONFIRMED && started;
            case CONFIRMED, CANCELLED -> false;
        };
        if (!allowed) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATUS_TRANSITION",
                    "허용되지 않는 상태 변경입니다: " + reservation.getStatus().name() + " → " + next.name());
        }
    }

    /** 예약 목록에 환자 이름·마스킹 연락처·초진 여부를 붙인다. 계정과 진료 완료 이력은 IN 조회 한 번씩이다. */
    List<HospitalReservationDtos.Item> items(UUID hospitalId, List<Reservation> list) {
        if (list.isEmpty()) return List.of();
        Set<UUID> patientIds = list.stream().map(Reservation::getPatientAccountId).collect(Collectors.toSet());
        Map<UUID, UserAccount> patients = accounts.findAllById(patientIds).stream().collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        Map<UUID, List<LocalDateTime>> completed = new HashMap<>();
        for (Object[] row : reservations.findCompletedVisits(hospitalId, patientIds)) {
            completed.computeIfAbsent((UUID) row[0], key -> new ArrayList<>()).add(((LocalDate) row[1]).atTime((LocalTime) row[2]));
        }
        return list.stream().map(reservation -> {
            LocalDateTime start = reservation.getReservationDate().atTime(reservation.getStartTime());
            boolean firstVisit = completed.getOrDefault(reservation.getPatientAccountId(), List.of()).stream().noneMatch(visit -> visit.isBefore(start));
            return HospitalReservationDtos.Item.from(reservation, patients.get(reservation.getPatientAccountId()), firstVisit);
        }).toList();
    }

    /** 인증 과정에서 DB로 확인한 소속 병원 ID를 반환한다. 경로·본문의 병원 ID는 받지 않는다. */
    private UUID ownHospital(AccountAuthenticationToken authentication) {
        UUID hospitalId = authentication.getAccount().hospitalId();
        access.requireOwnHospital(authentication, hospitalId);
        return hospitalId;
    }

    /** 같은 병원의 예약·운영 일정 쓰기를 잠그고 대기 중 병원이 정지됐는지도 다시 확인한다. */
    private UUID lockOwnHospital(AccountAuthenticationToken authentication) {
        UUID hospitalId = ownHospital(authentication);
        var hospital = hospitals.findForUpdate(hospitalId).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "HOSPITAL_NOT_FOUND", "병원을 찾을 수 없습니다."));
        if (hospital.getStatus() != HospitalStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "HOSPITAL_SUSPENDED", "이용 정지된 병원은 예약을 관리할 수 없습니다.");
        }
        return hospitalId;
    }

    /** 소속 병원의 예약만 잠가 조회하며 없거나 다른 병원 예약이면 같은 404를 반환한다. */
    private Reservation lockOwn(UUID hospitalId, UUID reservationId) {
        return reservations.findForHospitalUpdate(reservationId, hospitalId).orElseThrow(this::reservationNotFound);
    }

    /** 없거나 다른 병원 예약일 때의 공통 오류다. 다른 병원 예약의 존재 여부는 공개하지 않는다. */
    private ApiException reservationNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESERVATION_NOT_FOUND", "예약을 찾을 수 없습니다.");
    }
}
