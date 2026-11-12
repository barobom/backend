package com.barobom.backend.hospital;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 신청 또는 병원의 ID와 ISO 요일 번호(월=1, 일=7)를 묶는 일정 식별자다. */
@Embeddable
public class WeeklyHoursId implements Serializable {
    private static final long serialVersionUID = 1L;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "owner_id", length = 36) private UUID ownerId;
    @JdbcTypeCode(SqlTypes.TINYINT) @Column(name = "day_of_week", nullable = false) private int dayOfWeek;

    /** JPA가 일정 식별자를 복원할 때 사용하는 기본 생성자다. */
    protected WeeklyHoursId() { }
    /** 부모 ID와 월=1~일=7의 요일 번호로 복합 식별자를 만든다. */
    public WeeklyHoursId(UUID ownerId, int dayOfWeek) {
        // 1. 연결할 신청 또는 병원의 ID가 있는지 확인한다.
        this.ownerId = Objects.requireNonNull(ownerId);
        // 2. 유효한 요일 범위인지 확인한 뒤 저장한다.
        if (dayOfWeek < 1 || dayOfWeek > 7) throw new IllegalArgumentException("요일은 1~7이어야 합니다.");
        this.dayOfWeek = dayOfWeek;
    }
    /** 일정이 속한 신청 또는 병원의 ID를 반환한다. */
    public UUID getOwnerId() { return ownerId; }
    /** 월=1~일=7의 요일 번호를 반환한다. */
    public int getDayOfWeek() { return dayOfWeek; }
    /** 부모 ID와 요일이 모두 같으면 같은 일정 식별자로 판단한다. */
    @Override public boolean equals(Object other) {
        return this == other || other instanceof WeeklyHoursId that
                && dayOfWeek == that.dayOfWeek && Objects.equals(ownerId, that.ownerId);
    }
    /** 복합 식별자를 컬렉션과 JPA에서 비교할 때 사용할 해시를 반환한다. */
    @Override public int hashCode() { return Objects.hash(ownerId, dayOfWeek); }
}
