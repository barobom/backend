package com.barobom.backend.hospital.search;

import com.barobom.backend.auth.AuthDtos;
import com.barobom.backend.auth.Role;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.common.TimeConfig;
import com.barobom.backend.hospital.DepartmentCode;
import com.barobom.backend.hospital.Hospital;
import com.barobom.backend.hospital.HospitalInformation;
import com.barobom.backend.hospital.HospitalOperatingHours;
import com.barobom.backend.hospital.HospitalOperatingHoursRepository;
import com.barobom.backend.hospital.HospitalRepository;
import com.barobom.backend.hospital.HospitalStatus;
import com.barobom.backend.hospital.OperatingHours;
import com.barobom.backend.hospital.schedule.HospitalClosure;
import com.barobom.backend.hospital.schedule.HospitalClosureRepository;
import com.barobom.backend.hospital.schedule.HospitalScheduleDtos;
import com.barobom.backend.reservation.ReservationRepository;
import com.barobom.backend.reservation.ReservationSlots;
import com.barobom.backend.reservation.SlotCalculator;
import com.barobom.backend.reservation.TakenSlot;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 환자의 지도 범위 병원 탐색과 병원 상세 조회를 처리한다.
 * 이용 중(ACTIVE)인 병원만 보여주며, 진료 중 여부와 가장 빠른 예약은 예약 칸 계산(SlotCalculator)과 같은 규칙으로 구한다.
 */
@Service
public class HospitalSearchService {
    /** 한 페이지 기본·최대 건수다. */
    static final int DEFAULT_LIMIT = 20, MAX_LIMIT = 100;
    /** 커서로 건너뛸 수 있는 최대 건수다. 지도 화면에서 이보다 깊은 페이지는 쓰지 않는다. */
    static final int MAX_OFFSET = 10_000;
    /** 병원명 검색어 최대 길이다. */
    static final int KEYWORD_MAX = 100;
    /** 도보 1분 거리(m)다. 도보 분은 거리를 이 값으로 나눠 올림한다. */
    static final double WALK_METERS_PER_MINUTE = 67;
    private static final double EARTH_RADIUS_METERS = 6_371_000;

    private final HospitalRepository hospitals;
    private final HospitalSearchQuery query;
    private final HospitalOperatingHoursRepository operatingHours;
    private final HospitalClosureRepository closures;
    private final ReservationRepository reservations;
    private final ReservationSlots slots;

    /** 병원 조회와 진료 상태 계산에 필요한 저장소·시계를 연결한다. */
    public HospitalSearchService(HospitalRepository hospitals, HospitalSearchQuery query, HospitalOperatingHoursRepository operatingHours,
            HospitalClosureRepository closures, ReservationRepository reservations, ReservationSlots slots) {
        this.hospitals = hospitals; this.query = query; this.operatingHours = operatingHours;
        this.closures = closures; this.reservations = reservations; this.slots = slots;
    }

    /** 지도 범위 탐색 조건이다. departmentCode·keyword·center·cursor·limit은 선택이다. */
    public record SearchInput(Double south, Double north, Double west, Double east, DepartmentCode departmentCode, String keyword,
            Double centerLat, Double centerLng, String cursor, Integer limit) { }

    /** 지도 범위 안의 이용 중인 병원을 한 페이지 조회한다. 기준 위치가 있으면 가까운 순, 없으면 이름순이다. */
    @Transactional(readOnly = true)
    public HospitalSearchDtos.Page search(AuthDtos.Account caller, SearchInput input) {
        // 1. 입력을 검증한다. 범위는 south ≤ north, west ≤ east여야 한다.
        requirePatient(caller);
        requireLatitude(input.south(), "south"); requireLatitude(input.north(), "north");
        requireLongitude(input.west(), "west"); requireLongitude(input.east(), "east");
        if (input.south() > input.north() || input.west() > input.east()) {
            throw invalid("지도 범위는 south ≤ north, west ≤ east여야 합니다.");
        }
        Center center = center(input.centerLat(), input.centerLng());
        int limit = input.limit() == null ? DEFAULT_LIMIT : input.limit();
        if (limit < 1 || limit > MAX_LIMIT) throw invalid("limit은 1~" + MAX_LIMIT + "이어야 합니다.");
        int offset = offset(input.cursor());
        String keyword = input.keyword() == null || input.keyword().isBlank() ? null : input.keyword().strip();
        if (keyword != null && keyword.length() > KEYWORD_MAX) throw invalid("검색어는 " + KEYWORD_MAX + "자 이하여야 합니다.");
        // 2. 다음 페이지 여부를 알기 위해 limit+1건을 읽는다.
        BigDecimal scale = center == null ? null : BigDecimal.valueOf(Math.pow(Math.cos(Math.toRadians(center.latitude())), 2));
        List<Hospital> rows = query.find(new HospitalSearchQuery.Criteria(BigDecimal.valueOf(input.south()), BigDecimal.valueOf(input.north()),
                BigDecimal.valueOf(input.west()), BigDecimal.valueOf(input.east()),
                input.departmentCode() == null ? null : input.departmentCode().name(), keyword,
                center == null ? null : BigDecimal.valueOf(center.latitude()), center == null ? null : BigDecimal.valueOf(center.longitude()),
                scale, offset, limit + 1));
        boolean hasNext = rows.size() > limit;
        List<Hospital> page = hasNext ? rows.subList(0, limit) : rows;
        // 3. 페이지 병원들의 일정·휴무·예약을 한 번씩만 읽어 진료 상태를 계산한다.
        Map<UUID, HospitalSearchDtos.Openness> openness = openness(page.stream().map(Hospital::getId).toList());
        List<HospitalSearchDtos.Item> items = page.stream()
                .map(hospital -> HospitalSearchDtos.Item.from(hospital, distance(center, hospital.getInformation()), openness.get(hospital.getId())))
                .toList();
        return new HospitalSearchDtos.Page(items,
                new HospitalSearchDtos.PageInfo(hasNext ? Integer.toString(offset + limit) : null, hasNext));
    }

    /** 이용 중인 병원의 상세를 조회한다. 없거나 이용 정지된 병원은 404다. 좌표가 없는 병원도 상세는 조회된다. */
    @Transactional(readOnly = true)
    public HospitalSearchDtos.Detail detail(AuthDtos.Account caller, UUID hospitalId, Double centerLat, Double centerLng) {
        requirePatient(caller);
        Center center = center(centerLat, centerLng);
        Hospital hospital = hospitals.findById(hospitalId).filter(it -> it.getStatus() == HospitalStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "HOSPITAL_NOT_FOUND", "병원을 찾을 수 없습니다."));
        List<HospitalScheduleDtos.Day> weekly = operatingHours.findByIdOwnerIdOrderByIdDayOfWeekAsc(hospitalId).stream()
                .map(HospitalScheduleDtos.Day::from).toList();
        return HospitalSearchDtos.Detail.from(hospital, distance(center, hospital.getInformation()),
                openness(List.of(hospitalId)).get(hospitalId), weekly);
    }

    /** 병원별 진료 중 여부와 가장 빠른 예약 칸을 계산한다. 병원 수와 관계없이 조회는 세 번이다. */
    private Map<UUID, HospitalSearchDtos.Openness> openness(List<UUID> hospitalIds) {
        if (hospitalIds.isEmpty()) return Map.of();
        ZonedDateTime now = slots.now();
        LocalDate today = now.toLocalDate();
        LocalDate last = today.plusDays(SlotCalculator.BOOKING_DAYS - 1);
        // 1. 요일 일정, 기간 안 임시 휴무, 기간 안 취소되지 않은 예약 칸을 병원별로 묶는다.
        Map<UUID, Map<Integer, OperatingHours>> weekly = new HashMap<>();
        for (HospitalOperatingHours row : operatingHours.findByIdOwnerIdIn(hospitalIds)) {
            weekly.computeIfAbsent(row.getId().getOwnerId(), id -> new HashMap<>()).put(row.getId().getDayOfWeek(), row.getHours());
        }
        Map<UUID, Set<LocalDate>> closed = closures.findByHospitalIdInAndClosureDateBetween(hospitalIds, today, last).stream()
                .collect(Collectors.groupingBy(HospitalClosure::getHospitalId, Collectors.mapping(HospitalClosure::getClosureDate, Collectors.toSet())));
        Map<UUID, Map<LocalDate, Set<LocalTime>>> taken = new HashMap<>();
        for (TakenSlot slot : reservations.findTakenSlots(hospitalIds, today, last)) {
            taken.computeIfAbsent(slot.hospitalId(), id -> new HashMap<>()).computeIfAbsent(slot.date(), date -> new HashSet<>()).add(slot.startTime());
        }
        // 2. 병원마다 지금 진료 중인지와 오늘부터 14일 안의 첫 예약 가능 칸을 구한다.
        Map<UUID, HospitalSearchDtos.Openness> result = new HashMap<>();
        for (UUID id : hospitalIds) {
            Map<Integer, OperatingHours> days = weekly.getOrDefault(id, Map.of());
            Set<LocalDate> closedDates = closed.getOrDefault(id, Set.of());
            Map<LocalDate, Set<LocalTime>> takenByDate = taken.getOrDefault(id, Map.of());
            boolean openNow = openNow(days.get(today.getDayOfWeek().getValue()), closedDates.contains(today), now.toLocalTime());
            OffsetDateTime earliest = null;
            for (LocalDate date = today; earliest == null && !date.isAfter(last); date = date.plusDays(1)) {
                SlotCalculator.Day day = SlotCalculator.day(date, days.get(date.getDayOfWeek().getValue()), closedDates.contains(date),
                        takenByDate.getOrDefault(date, Set.of()), now);
                LocalDate slotDate = date;
                earliest = day.slots().stream().filter(SlotCalculator.Slot::bookable).findFirst()
                        .map(slot -> slotDate.atTime(slot.start()).atZone(TimeConfig.SEOUL).toOffsetDateTime()).orElse(null);
            }
            result.put(id, new HospitalSearchDtos.Openness(openNow, earliest));
        }
        return result;
    }

    /** 진료일이고 임시 휴무가 아니며, 현재 시각이 진료 시간 안이고 점심시간이 아니면 진료 중이다. */
    private static boolean openNow(OperatingHours hours, boolean temporaryClosed, LocalTime now) {
        if (hours == null || hours.isClosed() || temporaryClosed) return false;
        if (now.isBefore(hours.getOpenTime()) || !now.isBefore(hours.getCloseTime())) return false;
        return hours.getBreakStart() == null || now.isBefore(hours.getBreakStart()) || !now.isBefore(hours.getBreakEnd());
    }

    /** 기준 위치와 병원 좌표가 모두 있으면 하버사인 직선 거리와 도보 분을 계산한다. */
    private static HospitalSearchDtos.Distance distance(Center center, HospitalInformation info) {
        if (center == null || !info.hasCoordinates()) return HospitalSearchDtos.Distance.NONE;
        double lat1 = Math.toRadians(center.latitude()), lat2 = Math.toRadians(info.getLatitude().doubleValue());
        double dLat = lat2 - lat1, dLng = Math.toRadians(info.getLongitude().doubleValue() - center.longitude());
        double a = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(lat1) * Math.cos(lat2) * Math.pow(Math.sin(dLng / 2), 2);
        double meters = 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1, Math.sqrt(a)));
        // 표시하는 m 값과 도보 분이 어긋나지 않도록 반올림한 m로 도보 분을 계산한다.
        int rounded = (int) Math.round(meters);
        return new HospitalSearchDtos.Distance(rounded, (int) Math.ceil(rounded / WALK_METERS_PER_MINUTE));
    }

    /** 거리 계산 기준 위치다. */
    private record Center(double latitude, double longitude) { }

    /** centerLat·centerLng는 함께 보내거나 함께 생략해야 한다. */
    private static Center center(Double latitude, Double longitude) {
        if (latitude == null && longitude == null) return null;
        if (latitude == null || longitude == null) throw invalid("centerLat와 centerLng는 함께 보내야 합니다.");
        requireLatitude(latitude, "centerLat"); requireLongitude(longitude, "centerLng");
        return new Center(latitude, longitude);
    }

    /** 커서는 이 API가 준 nextCursor만 받는다. 없으면 첫 페이지다. */
    private static int offset(String cursor) {
        if (cursor == null || cursor.isBlank()) return 0;
        try {
            int offset = Integer.parseInt(cursor.strip());
            if (offset >= 0 && offset <= MAX_OFFSET) return offset;
        } catch (NumberFormatException ignored) {
            // 아래에서 같은 400으로 응답한다.
        }
        throw invalid("cursor가 올바르지 않습니다. 이전 응답의 nextCursor를 그대로 보내 주세요.");
    }

    /** 위도는 -90~90이다. */
    private static void requireLatitude(Double value, String name) {
        if (value == null || !Double.isFinite(value) || value < -90 || value > 90) throw invalid(name + "는 -90~90이어야 합니다.");
    }

    /** 경도는 -180~180이다. */
    private static void requireLongitude(Double value, String name) {
        if (value == null || !Double.isFinite(value) || value < -180 || value > 180) throw invalid(name + "는 -180~180이어야 합니다.");
    }

    /** 병원 탐색은 환자 화면에서만 사용한다. 보안 설정과 같은 규칙을 서비스에서도 확인한다. */
    private static void requirePatient(AuthDtos.Account caller) {
        if (caller.role() != Role.PATIENT) throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "환자만 병원을 탐색할 수 있습니다.");
    }

    /** 입력 오류 응답이다. */
    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }
}
