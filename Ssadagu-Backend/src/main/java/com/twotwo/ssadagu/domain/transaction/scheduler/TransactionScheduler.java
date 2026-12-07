package com.twotwo.ssadagu.domain.transaction.scheduler;

import com.twotwo.ssadagu.domain.product.entity.Product;
import com.twotwo.ssadagu.domain.product.repository.ProductRepository;
import com.twotwo.ssadagu.domain.transaction.entity.PaymentOrder;
import com.twotwo.ssadagu.domain.transaction.repository.PaymentOrderRepository;
import com.twotwo.ssadagu.domain.transaction.service.TransactionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class TransactionScheduler {

    private final ProductRepository productRepository;
    private final PaymentOrderRepository paymentOrderRepository;
    private final TransactionService transactionService;

    /**
     * 24시간 이상 '거래 중(TRADING)' 상태인 상품을 '판매 중(ON_SALE)'으로 되돌린다. 매 시간 0분 실행.
     * 예전에는 @EnableScheduling이 없어 한 번도 돌지 않았다.
     * 목록을 읽은 뒤 결제가 끝났을 수 있으므로, 상품마다 잠금을 걸고 상태를 다시 확인한 뒤에만 되돌린다.
     */
    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void cleanupExpiredTradingProducts() {
        LocalDateTime expirationTime = LocalDateTime.now().minusHours(24);
        List<Product> candidates = productRepository.findByStatusAndUpdatedAtBefore("TRADING", expirationTime);
        if (candidates.isEmpty()) {
            return;
        }

        int restored = 0;
        for (Product candidate : candidates) {
            Product locked = productRepository.findByIdWithLock(candidate.getId()).orElse(null);
            if (locked == null || !"TRADING".equals(locked.getStatus())
                    || paymentOrderRepository.existsByProductIdAndStatus(locked.getId(), PaymentOrder.PROCESSING)) {
                continue;
            }
            paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(locked.getId(), PaymentOrder.PENDING)
                    .ifPresent(PaymentOrder::expire);
            locked.cancelReservation();
            restored++;
            log.info("[Scheduler] 상품 {} 거래 만료로 판매중 복구", locked.getId());
        }
        log.info("[Scheduler] 만료 거래 정리 완료: 후보 {}건, 복구 {}건", candidates.size(), restored);
    }

    /**
     * 5분마다 이체 중으로 5분 넘게 남은 결제를 정산한다.
     * 이체는 성공했는데 서버 문제로 거래 기록·판매완료 저장이 안 된 경우를 마무리한다.
     */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT5M")
    public void reconcilePayments() {
        int done = transactionService.reconcileProcessing(LocalDateTime.now().minusMinutes(5));
        if (done > 0) {
            log.info("[Scheduler] 결제 정산 {}건 마무리", done);
        }
    }
}
