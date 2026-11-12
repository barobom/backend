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

    protected WeeklyHoursId() { }
    public WeeklyHoursId(UUID ownerId, int dayOfWeek) {
        this.ownerId = Objects.requireNonNull(ownerId);
        if (dayOfWeek < 1 || dayOfWeek > 7) throw new IllegalArgumentException("요일은 1~7이어야 합니다.");
        this.dayOfWeek = dayOfWeek;
    }
    public UUID getOwnerId() { return ownerId; }
    public int getDayOfWeek() { return dayOfWeek; }
    @Override public boolean equals(Object other) {
        return this == other || other instanceof WeeklyHoursId that
                && dayOfWeek == that.dayOfWeek && Objects.equals(ownerId, that.ownerId);
    }
    @Override public int hashCode() { return Objects.hash(ownerId, dayOfWeek); }
}
