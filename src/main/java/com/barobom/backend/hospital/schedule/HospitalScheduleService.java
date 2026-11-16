package com.barobom.backend.hospital.schedule;

import com.barobom.backend.common.ApiException;
import com.barobom.backend.common.TimeConfig;
import com.barobom.backend.hospital.*;
import com.barobom.backend.reservation.Reservation;
import com.barobom.backend.reservation.ReservationRepository;
import com.barobom.backend.reservation.ReservationStatus;
import com.barobom.backend.reservation.SlotCalculator;
import com.barobom.backend.security.AccountAuthenticationToken;
import com.barobom.backend.security.HospitalAccess;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 병원 담당자가 소속 병원의 요일별 운영 일정과 임시 휴무만 조회·변경하도록 처리한다. 병원 ID는 인증 정보에서만 얻는다. */
@Service
public class HospitalScheduleService {
    /** 임시 휴무 목록을 한 번에 조회할 수 있는 최대 기간(일)이다. */
    static final int MAX_CLOSURE_RANGE_DAYS = 366;
    private final HospitalAccess access;
    private final HospitalRepository hospitals;
    private final HospitalOperatingHoursRepository operatingHours;
    private final HospitalClosureRepository closures;
    private final ReservationRepository reservations;
    private final Clock clock;

    /** 소속 확인·병원 잠금·일정·휴무·예약 저장소와 기준 시계를 연결한다. */
    public HospitalScheduleService(HospitalAccess access, HospitalRepository hospitals,
            HospitalOperatingHoursRepository operatingHours, HospitalClosureRepository closures,
            ReservationRepository reservations, Clock clock) {
        this.access = access; this.hospitals = hospitals; this.operatingHours = operatingHours;
        this.closures = closures; this.reservations = reservations; this.clock = clock;
    }

    /** 소속 병원의 월~일 운영 일정을 조회한다. */
    @Transactional(readOnly = true)
    public HospitalScheduleDtos.Schedule schedule(AccountAuthenticationToken authentication) {
        UUID hospitalId = ownHospital(authentication);
        return HospitalScheduleDtos.Schedule.from(operatingHours.findByIdOwnerIdOrderByIdDayOfWeekAsc(hospitalId));
    }

    /** 7개 요일 일정을 검증한 뒤 병원 행을 잠그고 전체를 교체한다. 이미 잡힌 예약은 취소하지 않는다. */
    @Transactional
    public HospitalScheduleDtos.Schedule replaceSchedule(AccountAuthenticationToken authentication, HospitalScheduleDtos.ScheduleUpdate input) {
        // 1. 가입 신청과 같은 진료·점심·휴무 규칙으로 7개 요일을 검증한다.
        UUID hospitalId = ownHospital(authentication);
        var next = WeeklyHoursValidator.validate(input.weekly());
        // 2. 같은 병원의 일정 변경·휴무 지정·예약 쓰기가 겹치지 않도록 병원 행을 잠근다.
        lockHospital(hospitalId);
        // 3. 아직 시작하지 않은 확정 예약이 바뀐 일정의 진료 시간·점심과 맞지 않으면 409로 거부한다. 예약은 건드리지 않는다.
        var now = ZonedDateTime.now(clock.withZone(TimeConfig.SEOUL));
        boolean conflict = reservations.findByHospitalIdAndStatusAndReservationDateGreaterThanEqual(hospitalId, ReservationStatus.CONFIRMED, now.toLocalDate())
                .stream().filter(reservation -> upcoming(reservation, now))
                .anyMatch(reservation -> !SlotCalculator.fitsHours(next.get(reservation.getReservationDate().getDayOfWeek().getValue()), reservation.getStartTime()));
        if (conflict) throw reservationConflict("바뀐 운영 일정과 맞지 않는 확정 예약이 있습니다. 예약을 먼저 조정해 주세요.");
        // 4. 기존 행은 값만 바꾸고, 누락된 요일이 있으면 새로 만든다.
        var current = operatingHours.findByIdOwnerIdOrderByIdDayOfWeekAsc(hospitalId);
        var saved = new ArrayList<HospitalOperatingHours>();
        next.forEach((day, hours) -> {
            var row = current.stream().filter(it -> it.getId().getDayOfWeek() == day).findFirst().orElse(null);
            if (row == null) row = HospitalOperatingHours.of(hospitalId, day, hours);
            else row.change(hours);
            saved.add(row);
        });
        operatingHours.saveAllAndFlush(saved);
        return HospitalScheduleDtos.Schedule.from(operatingHours.findByIdOwnerIdOrderByIdDayOfWeekAsc(hospitalId));
    }

    /** 기간 안의 임시 휴무를 날짜순으로 조회한다. 양 끝 날짜를 포함한다. */
    @Transactional(readOnly = true)
    public HospitalScheduleDtos.ClosureList closures(AccountAuthenticationToken authentication, LocalDate from, LocalDate to) {
        UUID hospitalId = ownHospital(authentication);
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_CLOSURE_RANGE_DAYS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "조회 기간은 from ≤ to이고 최대 366일이어야 합니다.");
        }
        return new HospitalScheduleDtos.ClosureList(closures.findByHospitalIdAndClosureDateBetweenOrderByClosureDateAsc(hospitalId, from, to)
                .stream().map(HospitalScheduleDtos.Closure::from).toList());
    }

    /** 오늘(Asia/Seoul) 이후 날짜에 임시 휴무를 추가한다. 같은 날짜가 이미 있으면 409다. */
    @Transactional
    public HospitalScheduleDtos.Closure addClosure(AccountAuthenticationToken authentication, HospitalScheduleDtos.ClosureInput input) {
        // 1. 지난 날짜는 휴무로 지정할 수 없다. 날짜 경계는 병원 기준 시간대다.
        UUID hospitalId = ownHospital(authentication);
        if (input.date().isBefore(LocalDate.now(clock.withZone(TimeConfig.SEOUL)))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "임시 휴무는 오늘 이후 날짜만 지정할 수 있습니다.");
        }
        // 2. 병원 행을 잠가 같은 날짜의 동시 추가와 예약 쓰기를 순서대로 처리한다.
        lockHospital(hospitalId);
        if (closures.existsByHospitalIdAndClosureDate(hospitalId, input.date())) throw closureExists();
        // 3. 그날 아직 시작하지 않은 확정 예약이 있으면 409로 거부한다. 예약은 자동 취소하지 않는다.
        var now = ZonedDateTime.now(clock.withZone(TimeConfig.SEOUL));
        if (reservations.findByHospitalIdAndStatusAndReservationDate(hospitalId, ReservationStatus.CONFIRMED, input.date())
                .stream().anyMatch(reservation -> upcoming(reservation, now))) {
            throw reservationConflict("그날 확정 예약이 있어 임시 휴무로 지정할 수 없습니다.");
        }
        // 4. 작성자·시각은 서버가 정한다. UNIQUE 위반은 잠금 밖 경쟁에 대비한 마지막 방어선이다.
        var closure = HospitalClosure.of(hospitalId, input.date(), input.reason(), authentication.getAccount().id(),
                Instant.now(clock).truncatedTo(ChronoUnit.MICROS));
        try {
            closures.saveAndFlush(closure);
        } catch (DataIntegrityViolationException duplicate) {
            throw closureExists();
        }
        return HospitalScheduleDtos.Closure.from(closure);
    }

    /** 소속 병원의 임시 휴무를 삭제한다. 다른 병원의 휴무 ID는 존재 여부를 숨기고 404로 응답한다. */
    @Transactional
    public void deleteClosure(AccountAuthenticationToken authentication, UUID closureId) {
        UUID hospitalId = ownHospital(authentication);
        lockHospital(hospitalId);
        var closure = closures.findByIdAndHospitalId(closureId, hospitalId).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "CLOSURE_NOT_FOUND", "임시 휴무를 찾을 수 없습니다."));
        closures.delete(closure);
        closures.flush();
    }

    /** 인증 과정에서 DB로 확인한 소속 병원 ID를 반환한다. 경로·본문의 병원 ID는 받지 않는다. */
    private UUID ownHospital(AccountAuthenticationToken authentication) {
        UUID hospitalId = authentication.getAccount().hospitalId();
        access.requireOwnHospital(authentication, hospitalId);
        return hospitalId;
    }

    /** 병원 단위 쓰기를 직렬화하도록 소속 병원 행을 잠근다. */
    private void lockHospital(UUID hospitalId) {
        hospitals.findForUpdate(hospitalId).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "HOSPITAL_NOT_FOUND", "병원을 찾을 수 없습니다."));
    }

    /** 예약 시작 시각이 아직 오지 않았는지 확인한다. 지난 확정 예약은 일정 변경과 충돌로 보지 않는다. */
    private boolean upcoming(Reservation reservation, ZonedDateTime now) {
        return reservation.getReservationDate().atTime(reservation.getStartTime()).isAfter(now.toLocalDateTime());
    }

    /** 기존 확정 예약과 충돌할 때 사용할 오류다. */
    private ApiException reservationConflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, "RESERVATION_CONFLICT", message);
    }

    /** 같은 날짜의 휴무가 이미 있을 때 사용할 오류다. */
    private ApiException closureExists() {
        return new ApiException(HttpStatus.CONFLICT, "CLOSURE_ALREADY_EXISTS", "같은 날짜에 이미 임시 휴무가 있습니다.");
    }
}
