package com.barobom.backend.admin.patient;

import com.barobom.backend.auth.*;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 관리자 환자 목록에 필요한 최소 정보와 이용 상태 변경 요청·결과를 정의한다. */
public final class PatientManagementDtos {
    /** DTO를 모은 클래스이므로 직접 생성하지 않는다. */
    private PatientManagementDtos() { }

    /** 환자 관리 표의 한 행이며 이메일·휴대전화는 마스킹한 값만 제공한다. */
    @Schema(name = "ManagedPatient")
    public record Item(UUID id, String name,
            @Schema(nullable = true, description = "이메일 아이디 일부를 숨김. 지원하지 않는 기존 형식은 null") String maskedEmail,
            @Schema(nullable = true, description = "010-****-0000 형식. 기존 미입력·지원 형식 외 값은 null") String maskedPhoneNumber,
            Instant joinedAt,
            @Schema(nullable = true, description = "예약 기능 구현 전에는 null. 화면에서 —로 표시") Integer reservationCount,
            AccountStatus status) {
        /** 원본 연락처·비밀번호·동의 기록을 제외하고 환자 목록 항목을 만든다. */
        public static Item from(UserAccount account) {
            return new Item(account.getId(), account.getName(), maskEmail(account.getEmail()), maskPhone(account.getPhoneNumber()),
                    account.getCreatedAt(), null, account.getStatus());
        }
    }

    /** 검색 조건에 맞는 환자 전체 건수와 0부터 시작하는 페이지를 전달한다. */
    public record PatientPage(List<Item> items, int page, int size, long totalElements, int totalPages, boolean hasNext) { }

    /** SUSPENDED로 환자 이용 정지, ACTIVE로 해제를 요청한다. */
    @Schema(name = "PatientStatusChange")
    public record StatusChange(@NotNull AccountStatus status) { }

    /** 마지막 상태와 서버가 기록한 처리자·시각을 반환하며 전체 이력은 제공하지 않는다. */
    @Schema(name = "PatientStatusResult")
    public record StatusResult(UUID id, AccountStatus status,
            @Schema(nullable = true, description = "정지·해제 이력이 없으면 null") UUID statusChangedBy,
            @Schema(nullable = true) Instant statusChangedAt) {
        /** 저장된 상태만 응답하며 클라이언트가 보낸 처리자·시각은 사용하지 않는다. */
        public static StatusResult from(UserAccount account) {
            return new StatusResult(account.getId(), account.getStatus(), account.getStatusChangedBy(), account.getStatusChangedAt());
        }
    }

    /** 짧은 이메일 아이디도 원문이 전부 드러나지 않도록 길이에 따라 가린다. */
    private static String maskEmail(String email) {
        // 1. 지원하지 않는 기존 값은 그대로 노출하지 않는다.
        if (email == null || email.chars().anyMatch(Character::isWhitespace)) return null;
        int at = email.indexOf('@');
        if (at < 1 || at != email.lastIndexOf('@') || at == email.length() - 1) return null;
        // 2. 아이디 앞 최대 2글자와 끝 1글자만 남기고 도메인은 표시한다.
        int[] letters = email.substring(0, at).codePoints().toArray();
        String first = new String(letters, 0, letters.length >= 4 ? 2 : letters.length >= 2 ? 1 : 0);
        String last = letters.length >= 3 ? new String(letters, letters.length - 1, 1) : "";
        return first + "***" + last + email.substring(at);
    }

    /** 저장된 국내 휴대전화의 뒷자리만 남기며 미입력·지원 형식 외 값은 숨긴다. */
    private static String maskPhone(String phone) {
        if (phone == null) return null;
        String digits = phone.replace("-", "");
        return digits.matches("010[0-9]{8}") ? "010-****-" + digits.substring(7) : null;
    }
}
