package com.barobom.backend.common;

/** 관리자·병원 화면에 연락처 원문 대신 보여 줄 마스킹 값을 만든다. 원문은 로그나 응답에 남기지 않는다. */
public final class ContactMasking {
    /** 규칙만 제공하므로 직접 생성하지 않는다. */
    private ContactMasking() { }

    /** 저장된 국내 휴대전화의 뒷자리만 남긴다(010-****-0000). 미입력·지원 형식 외 값은 null로 숨긴다. */
    public static String phone(String phone) {
        if (phone == null) return null;
        String digits = phone.replace("-", "");
        return digits.matches("010[0-9]{8}") ? "010-****-" + digits.substring(7) : null;
    }
}
