package com.barobom.backend.auth;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

/** 로그인 계정을 조회하고 병원 승인 중 필요한 계정 행을 잠근다. */
public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {
    /** 정규화된 이메일로 로그인 계정을 조회한다. */
    Optional<UserAccount> findByEmail(String email);

    /** 심사 중 관리자 역할이 바뀌지 않도록 검토자 계정을 읽기 잠금으로 확인한다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select account from UserAccount account where account.id = :id")
    Optional<UserAccount> findForReview(@Param("id") UUID id);

    /** 승인과 다른 계정 변경이 엇갈리지 않도록 신청자 계정을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select account from UserAccount account where account.id = :id")
    Optional<UserAccount> findForUpdate(@Param("id") UUID id);
}
