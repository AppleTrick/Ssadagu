package com.twotwo.ssadagu.domain.account.repository;

import com.twotwo.ssadagu.domain.account.entity.UserAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {
    Optional<UserAccount> findByUserId(Long userId);

    // 같은 계좌를 다른 사용자가 이미 등록했는지 (계좌 해시 기준)
    boolean existsByAccountHashAndUserIdNot(String accountHash, Long userId);
    Optional<UserAccount> findByAccountNumber(String accountNumber);
}
