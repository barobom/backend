package com.barobom.backend.reservation;

import com.barobom.backend.auth.AuthDtos;
import com.barobom.backend.auth.Role;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.common.TimeConfig;
import com.barobom.backend.hospital.Hospital;
import com.barobom.backend.hospital.HospitalRepository;
import com.barobom.backend.hospital.HospitalStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 환자의 예약 가능 시간 조회와 예약 생성·조회·일정 변경·취소를 처리한다.
 * 예약자는 인증된 계정으로만 정하고, 같은 병원에 대한 쓰기는 병원 행 잠금으로 순서대로 처리한다.
 */
@Service
public class PatientReservationService {
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final Set<ReservationStatus> ACTIVE = EnumSet.of(ReservationStatus.CONFIRMED, ReservationStatus.CHECKED_IN);
    private final HospitalRepository hospitals;
    private final ReservationRepository reservations;
    private final ReservationSlots slots;

    /** 병원·예약 저장소와 칸 계산 기능을 연결한다. */
    public PatientReservationService(HospitalRepository hospitals, ReservationRepository reservations, ReservationSlots slots) {
        this.hospitals = hospitals; this.reservations = reservations; this.slots = slots;
    }

    /** 이용 중인 병원의 날짜별 예약 가능 칸을 계산한다. 결과가 예약 성공을 보장하지는 않는다. */
    @Transactional(readOnly = true)
    public ReservationDtos.Availability availability(AuthDtos.Account caller, UUID hospitalId, LocalDate date) {
        requirePatient(caller);
        activeHospital(hospitals.findById(hospitalId));
        return ReservationDtos.Availability.from(hospitalId, slots.day(hospitalId, date, null));
    }

    /** Idempotency-Key 확인 → 병원 행 잠금 → 칸 재검사 → 저장 순서로 예약을 만든다. 같은 키의 같은 요청은 기존 예약을 반환한다. */
    @Transactional
    public ReservationDtos.Detail create(AuthDtos.Account caller, String idempotencyKey, ReservationDtos.Create input) {
        // 1. 키 형식을 확인하고 같은 키의 기존 예약이 있으면 본문을 비교해 그대로 반환한다.
        requirePatient(caller);
        String key = idempotencyKey == null ? "" : idempotencyKey.strip();
        if (!IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Idempotency-Key는 영문·숫자·_·- 8~64자여야 합니다.");
        }
        String fingerprint = fingerprint(input);
        var replay = replay(caller.id(), key, fingerprint);
        if (replay.isPresent()) return replay.get();
        // 2. 같은 병원의 예약·일정 쓰기를 직렬화하도록 병원 행을 잠근다. 잠금 대기 중 같은 키가 저장됐을 수 있어 다시 확인한다.
        Hospital hospital = activeHospital(hospitals.findForUpdate(input.hospitalId()));
        replay = replay(caller.id(), key, fingerprint);
        if (replay.isPresent()) return replay.get();
        // 3. 트랜잭션 안에서 칸을 다시 검사한다.
        LocalDateTime start = seoulSlot(input.startsAt());
        requireOpen(hospital.getId(), start, null);
        // 4. 저장한다. UNIQUE 위반은 잠금 밖 경쟁에 대비한 마지막 방어선이다.
        Instant now = slots.now().toInstant().truncatedTo(ChronoUnit.MICROS);
        var reservation = Reservation.confirm(hospital.getId(), caller.id(), start.toLocalDate(), start.toLocalTime(),
                start.toLocalTime().plusMinutes(SlotCalculator.SLOT_MINUTES), input.symptom(), key, fingerprint, now);
        try {
            reservations.saveAndFlush(reservation);
        } catch (DataIntegrityViolationException conflict) {
            throw uniqueConflict(conflict);
        }
        return ReservationDtos.Detail.from(reservation, hospital, today());
    }

    /** 내 예약을 다가오는 예약(가까운 순) 또는 지난 예약(최근 순)으로 나눠 조회한다. */
    @Transactional(readOnly = true)
    public ReservationDtos.Page list(AuthDtos.Account caller, String period, int page, int size) {
        requirePatient(caller);
        if (page < 0 || size < 1 || size > 50 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "page는 0 이상, size는 1~50이어야 합니다.");
        }
        var now = slots.now();
        var request = PageRequest.of(page, size);
        var result = switch (period == null ? "UPCOMING" : period.strip()) {
            case "UPCOMING" -> reservations.findUpcoming(caller.id(), ACTIVE, now.toLocalDate(), now.toLocalTime(), request);
            case "PAST" -> reservations.findPast(caller.id(), ACTIVE, now.toLocalDate(), now.toLocalTime(), request);
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "period는 UPCOMING 또는 PAST여야 합니다.");
        };
        // 목록 병원 정보는 IN 조회 한 번으로 가져온다.
        Map<UUID, Hospital> byId = hospitals.findAllById(result.getContent().stream().map(Reservation::getHospitalId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Hospital::getId, Function.identity()));
        return new ReservationDtos.Page(result.getContent().stream()
                .map(reservation -> ReservationDtos.Item.from(reservation, byId.get(reservation.getHospitalId()), now.toLocalDate())).toList(),
                page, size, result.getTotalElements(), result.getTotalPages(), result.hasNext());
    }

    /** 내 예약 상세를 조회한다. 다른 환자의 예약은 404다. */
    @Transactional(readOnly = true)
    public ReservationDtos.Detail detail(AuthDtos.Account caller, UUID reservationId) {
        requirePatient(caller);
        var reservation = reservations.findByIdAndPatientAccountId(reservationId, caller.id()).orElseThrow(this::notFound);
        return ReservationDtos.Detail.from(reservation, hospitals.findById(reservation.getHospitalId()).orElseThrow(), today());
    }

    /** 확정 상태이고 시작 전인 예약을 새 칸으로 옮긴다. 충돌하면 409이며 기존 예약은 그대로 남는다. */
    @Transactional
    public ReservationDtos.Detail reschedule(AuthDtos.Account caller, UUID reservationId, ReservationDtos.Reschedule input) {
        // 1. 본인 예약인지 확인하고 병원 → 예약 순서로 잠근다. 생성·일정 변경과 같은 잠금 순서다.
        requirePatient(caller);
        UUID hospitalId = reservations.findByIdAndPatientAccountId(reservationId, caller.id()).orElseThrow(this::notFound).getHospitalId();
        Hospital hospital = activeHospital(hospitals.findForUpdate(hospitalId));
        var reservation = lockOwn(caller, reservationId);
        // 2. 버전과 상태, 시작 전 여부를 확인한다.
        requireVersion(reservation, input.expectedVersion());
        requireChangeable(reservation);
        // 3. 새 칸을 생성과 같은 규칙으로 검사한다. 자기 칸은 비어 있는 것으로 본다.
        LocalDateTime start = seoulSlot(input.startsAt());
        if (start.toLocalDate().equals(reservation.getReservationDate()) && start.toLocalTime().equals(reservation.getStartTime())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "현재 예약과 같은 시간입니다.");
        }
        requireOpen(hospitalId, start, reservation.getId());
        reservation.reschedule(start.toLocalDate(), start.toLocalTime(), start.toLocalTime().plusMinutes(SlotCalculator.SLOT_MINUTES),
                caller.id(), slots.now().toInstant().truncatedTo(ChronoUnit.MICROS));
        try {
            reservations.saveAndFlush(reservation);
        } catch (DataIntegrityViolationException conflict) {
            throw uniqueConflict(conflict);
        }
        return ReservationDtos.Detail.from(reservation, hospital, today());
    }

    /** 확정 상태이고 시작 전인 예약을 취소한다. 이미 취소된 예약은 기존 기록을 유지하고 그대로 반환한다. */
    @Transactional
    public ReservationDtos.Detail cancel(AuthDtos.Account caller, UUID reservationId, ReservationDtos.Cancel input) {
        requirePatient(caller);
        var reservation = lockOwn(caller, reservationId);
        Hospital hospital = hospitals.findById(reservation.getHospitalId()).orElseThrow();
        // 같은 취소의 재요청은 버전과 관계없이 기존 결과를 반환한다.
        if (reservation.getStatus() == ReservationStatus.CANCELLED) return ReservationDtos.Detail.from(reservation, hospital, today());
        requireVersion(reservation, input.expectedVersion());
        requireChangeable(reservation);
        reservation.cancel(caller.id(), input.reason(), slots.now().toInstant().truncatedTo(ChronoUnit.MICROS));
        reservations.saveAndFlush(reservation);
        return ReservationDtos.Detail.from(reservation, hospital, today());
    }

    /** 같은 키의 예약이 있으면 본문이 같을 때만 반환하고 다르면 409다. */
    private Optional<ReservationDtos.Detail> replay(UUID patientId, String key, String fingerprint) {
        return reservations.findByPatientAccountIdAndIdempotencyKey(patientId, key).map(existing -> {
            if (!existing.getIdempotencyFingerprint().equals(fingerprint)) {
                throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "같은 Idempotency-Key로 다른 예약 요청을 보냈습니다.");
            }
            return ReservationDtos.Detail.from(existing, hospitals.findById(existing.getHospitalId()).orElseThrow(), today());
        });
    }

    /** 칸이 예약 가능하지 않으면 이유에 맞는 오류를 던진다. */
    private void requireOpen(UUID hospitalId, LocalDateTime start, UUID excludeReservationId) {
        var reason = slots.check(hospitalId, start.toLocalDate(), start.toLocalTime(), excludeReservationId);
        if (reason == SlotCalculator.Reason.OPEN) return;
        if (reason == SlotCalculator.Reason.FULL) throw slotTaken();
        throw new ApiException(HttpStatus.BAD_REQUEST, "RESERVATION_SLOT_UNAVAILABLE", "예약할 수 없는 시간입니다: " + reason.name());
    }

    /** 요청 시각을 Asia/Seoul 칸 시작 시각으로 바꾼다. 초·나노초가 있으면 칸 경계가 아니므로 400이다. */
    private LocalDateTime seoulSlot(OffsetDateTime startsAt) {
        LocalDateTime local = startsAt.atZoneSameInstant(TimeConfig.SEOUL).toLocalDateTime();
        if (local.getSecond() != 0 || local.getNano() != 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "RESERVATION_SLOT_UNAVAILABLE", "예약할 수 없는 시간입니다: OUTSIDE_HOURS");
        }
        return local;
    }

    /** 확정 상태이고 아직 시작하지 않은 예약만 바꿀 수 있다. */
    private void requireChangeable(Reservation reservation) {
        var now = slots.now();
        LocalDateTime start = reservation.getReservationDate().atTime(reservation.getStartTime());
        if (reservation.getStatus() != ReservationStatus.CONFIRMED || !start.isAfter(now.toLocalDateTime())) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATUS_TRANSITION", "확정 상태이고 진료 시각 전인 예약만 변경·취소할 수 있습니다.");
        }
    }

    /** 화면이 본 버전과 현재 버전이 다르면 409다. */
    private void requireVersion(Reservation reservation, long expectedVersion) {
        if (reservation.apiVersion() != expectedVersion) {
            throw new ApiException(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION", "예약이 다른 곳에서 변경되었습니다. 다시 조회해 주세요.");
        }
    }

    /** 본인 예약을 잠가 조회한다. 다른 환자의 예약은 존재 여부를 숨기고 404다. */
    private Reservation lockOwn(AuthDtos.Account caller, UUID reservationId) {
        var reservation = reservations.findForUpdate(reservationId).orElseThrow(this::notFound);
        if (!reservation.getPatientAccountId().equals(caller.id())) throw notFound();
        return reservation;
    }

    /** 이용 중인 병원만 예약 대상으로 인정한다. 정지·없는 병원은 404다. */
    private Hospital activeHospital(Optional<Hospital> hospital) {
        return hospital.filter(it -> it.getStatus() == HospitalStatus.ACTIVE).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "HOSPITAL_NOT_FOUND", "병원을 찾을 수 없습니다."));
    }

    /** UNIQUE 위반을 칸 충돌 또는 같은 키 동시 요청으로 구분한다. */
    private ApiException uniqueConflict(DataIntegrityViolationException conflict) {
        String message = String.valueOf(conflict.getMostSpecificCause().getMessage());
        if (message.contains("uk_reservations_idempotency")) {
            return new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "같은 Idempotency-Key의 요청이 처리 중입니다. 잠시 후 다시 조회해 주세요.");
        }
        return slotTaken();
    }

    /** 같은 칸에 활성 예약이 이미 있을 때의 오류다. */
    private ApiException slotTaken() {
        return new ApiException(HttpStatus.CONFLICT, "SLOT_NOT_AVAILABLE", "이미 예약된 시간입니다. 다른 시간을 선택해 주세요.");
    }

    /** 없거나 본인 예약이 아닐 때의 오류다. */
    private ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESERVATION_NOT_FOUND", "예약을 찾을 수 없습니다.");
    }

    /** 서비스 내부 호출에서도 환자만 이용하도록 역할을 확인한다. */
    private void requirePatient(AuthDtos.Account caller) {
        if (caller.role() != Role.PATIENT) throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "환자만 예약할 수 있습니다.");
    }

    /** Asia/Seoul 기준 오늘이다. */
    private LocalDate today() { return slots.now().toLocalDate(); }

    /** 병원·시작 시각(UTC 순간)·증상을 묶은 SHA-256 값이다. 원문은 저장하지 않는다. */
    private static String fingerprint(ReservationDtos.Create input) {
        String canonical = input.hospitalId() + "|" + input.startsAt().toInstant() + "|" + Objects.toString(input.symptom(), "");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
