package com.barobom.backend.hospital;

import com.barobom.backend.common.ApiException;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;

/** 가입 신청과 운영 일정 변경이 같은 월~일 진료·점심·휴무 규칙을 쓰도록 입력을 검증한다. 저장은 하지 않는다. */
public final class WeeklyHoursValidator {
    /** 규칙만 제공하는 클래스이므로 직접 생성하지 않는다. */
    private WeeklyHoursValidator() { }

    /** 한 요일 입력의 공통 모양이다. 시각은 형식 검증을 마친 HH:mm 문자열이다. */
    public interface Day {
        /** 월=1~일=7의 요일 번호다. */
        Integer dayOfWeek();
        /** 정기 휴무 여부다. */
        Boolean closed();
        /** 진료 시작 시각이며 휴무일에는 null이다. */
        String openTime();
        /** 진료 종료 시각이며 휴무일에는 null이다. */
        String closeTime();
        /** 점심 시작 시각이며 점심이 없으면 null이다. */
        String breakStart();
        /** 점심 종료 시각이며 점심이 없으면 null이다. */
        String breakEnd();
    }

    /** 월~일이 한 번씩 있는지 확인하고 요일 순서로 정렬한 운영 시간을 반환한다. */
    public static Map<Integer, OperatingHours> validate(List<? extends Day> input) {
        Map<Integer, OperatingHours> result = new TreeMap<>();
        for (var day : input) {
            // 1. 같은 요일을 여러 번 제출하거나 휴무일에 시간을 보내는 것을 막는다.
            if (result.containsKey(day.dayOfWeek())) throw invalid();
            if (day.closed()) {
                if (day.openTime() != null || day.closeTime() != null || day.breakStart() != null || day.breakEnd() != null) throw invalid();
                result.put(day.dayOfWeek(), OperatingHours.closedDay());
                continue;
            }
            // 2. 진료일의 시작·종료와 점심시간 쌍을 확인한다.
            if (day.openTime() == null || day.closeTime() == null || (day.breakStart() == null) != (day.breakEnd() == null)) throw invalid();
            LocalTime open = LocalTime.parse(day.openTime()), close = LocalTime.parse(day.closeTime());
            LocalTime start = day.breakStart() == null ? null : LocalTime.parse(day.breakStart());
            LocalTime end = day.breakEnd() == null ? null : LocalTime.parse(day.breakEnd());
            // 3. 점심시간은 진료 시간 안에 있어야 하며 모든 시작 시각은 종료보다 빨라야 한다.
            if (!open.isBefore(close) || start != null && (start.isBefore(open) || !start.isBefore(end) || end.isAfter(close))) throw invalid();
            result.put(day.dayOfWeek(), OperatingHours.openDay(open, close, start, end));
        }
        if (result.size() != 7) throw invalid();
        return result;
    }

    /** 잘못된 운영 일정은 저장 오류 대신 공통 입력 오류로 안내한다. */
    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "월~일의 진료·점심시간과 휴무 설정을 확인해 주세요.");
    }
}
