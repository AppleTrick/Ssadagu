package com.twotwo.ssadagu.domain.transaction.repository;

import com.twotwo.ssadagu.domain.transaction.entity.PaymentOrder;
import org.springframework.data.jpa.repository.JpaRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {

    /** 상품에 걸린 대기 중 결제 요청 (상품 잠금 안에서 부르므로 동시에 둘이 생기지 않는다) */
    Optional<PaymentOrder> findFirstByProductIdAndStatusOrderByIdDesc(Long productId, String status);

    boolean existsByProductIdAndStatus(Long productId, String status);

    /** 정산 스케줄러: 이체 중으로 남은 결제 (updatedAt 기준으로 오래된 것) */
    List<PaymentOrder> findByStatusAndUpdatedAtBefore(String status, LocalDateTime before);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE PaymentOrder o SET o.status = 'PROCESSING', o.updatedAt = LOCAL DATETIME WHERE o.id = :id AND o.status = 'PENDING'")
    int markProcessing(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE PaymentOrder o SET o.bankTransactionId = :bankTxId, o.updatedAt = LOCAL DATETIME WHERE o.id = :id AND o.status = 'PROCESSING'")
    int recordTransferred(@Param("id") Long id, @Param("bankTxId") String bankTxId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE PaymentOrder o SET o.status = 'PENDING', o.updatedAt = LOCAL DATETIME WHERE o.id = :id AND o.status = 'PROCESSING' AND o.bankTransactionId IS NULL")
    int revertToPending(@Param("id") Long id);
}
