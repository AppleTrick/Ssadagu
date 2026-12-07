package com.twotwo.ssadagu.domain.transaction.repository;

import com.twotwo.ssadagu.domain.transaction.entity.PaymentOrder;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {

    /** 상품에 걸린 대기 중 결제 요청 (상품 잠금 안에서 부르므로 동시에 둘이 생기지 않는다) */
    Optional<PaymentOrder> findFirstByProductIdAndStatusOrderByIdDesc(Long productId, String status);
}
