package com.barobom.backend.hospital.search;

import com.barobom.backend.common.LikePatterns;
import com.barobom.backend.hospital.Hospital;
import com.barobom.backend.hospital.HospitalStatus;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 지도 범위 안의 이용 중인 병원을 조건에 맞게 한 페이지만 조회한다.
 * 선택 조건이 있을 때만 JPQL 조건을 붙이며, 거리 계산과 응답 변환은 서비스가 담당한다.
 */
@Component
class HospitalSearchQuery {
    private final EntityManager entities;

    /** 동적 JPQL을 실행할 EntityManager를 연결한다. */
    HospitalSearchQuery(EntityManager entities) { this.entities = entities; }

    /** 검색 조건이다. departmentCode·keyword·center는 선택이며, center가 있으면 가까운 순으로 정렬한다. */
    record Criteria(BigDecimal south, BigDecimal north, BigDecimal west, BigDecimal east, String departmentCode, String keyword,
            BigDecimal centerLat, BigDecimal centerLng, BigDecimal longitudeScaleSquared, int offset, int limit) { }

    /** offset부터 limit건을 조회한다. 다음 페이지 여부는 호출한 쪽이 limit+1로 요청해 판단한다. */
    List<Hospital> find(Criteria criteria) {
        // 1. ACTIVE이면서 좌표가 지도 범위 안에 있는 병원만 대상으로 한다. 좌표가 NULL이면 between에서 빠진다.
        StringBuilder jpql = new StringBuilder("""
                select h from Hospital h
                where h.status = :status
                  and h.information.latitude between :south and :north
                  and h.information.longitude between :west and :east""");
        if (criteria.departmentCode() != null) jpql.append(" and h.information.departmentCode = :department");
        if (criteria.keyword() != null) jpql.append(" and h.information.name like :keyword escape '!'");
        // 2. 기준 위치가 있으면 위도에 따른 경도 축척을 반영한 평면 거리 제곱으로 정렬한다. 지도 범위 안에서는 실제 거리 순서와 같다.
        //    Hibernate는 ORDER BY의 바인딩 파라미터 타입을 추론하지 못하므로, 서비스가 범위를 검증한 숫자만 문자열로 넣는다.
        if (criteria.centerLat() != null) {
            String lat = "(" + criteria.centerLat().toPlainString() + ")", lng = "(" + criteria.centerLng().toPlainString() + ")";
            String scale = "(" + criteria.longitudeScaleSquared().toPlainString() + ")";
            jpql.append(" order by (h.information.latitude - ").append(lat).append(") * (h.information.latitude - ").append(lat)
                    .append(") + (h.information.longitude - ").append(lng).append(") * (h.information.longitude - ").append(lng)
                    .append(") * ").append(scale).append(", h.id");
        } else {
            jpql.append(" order by h.information.name, h.id");
        }
        // 3. 선택 조건에 해당하는 값만 연결하고 한 페이지만 읽는다.
        var query = entities.createQuery(jpql.toString(), Hospital.class)
                .setParameter("status", HospitalStatus.ACTIVE)
                .setParameter("south", criteria.south()).setParameter("north", criteria.north())
                .setParameter("west", criteria.west()).setParameter("east", criteria.east());
        if (criteria.departmentCode() != null) query.setParameter("department", criteria.departmentCode());
        if (criteria.keyword() != null) query.setParameter("keyword", LikePatterns.contains(criteria.keyword()));
        return query.setFirstResult(criteria.offset()).setMaxResults(criteria.limit()).getResultList();
    }
}
