package com.barobom.backend.common;

/** JPQL LIKE 부분 검색에 쓰는 패턴을 만든다. 쿼리는 `escape '!'`를 함께 써야 한다. */
public final class LikePatterns {
    /** 규칙만 제공하므로 직접 생성하지 않는다. */
    private LikePatterns() { }

    /** %·_·!를 !로 이스케이프해 검색어 자체를 포함하는 값을 찾는 패턴이다. */
    public static String contains(String term) {
        return "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
