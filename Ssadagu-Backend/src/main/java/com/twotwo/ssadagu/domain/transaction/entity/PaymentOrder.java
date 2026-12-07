package com.twotwo.ssadagu.domain.transaction.entity;

import com.twotwo.ssadagu.domain.chat.entity.ChatRoom;
import com.twotwo.ssadagu.domain.product.entity.Product;
import com.twotwo.ssadagu.domain.user.entity.User;
import com.twotwo.ssadagu.global.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * 판매자가 채팅방에서 보낸 결제 요청.
 * 예전에는 결제 요청을 저장하지 않아, 승인 때 구매자 id와 금액을 클라이언트가 보낸 값 그대로 썼다
 * (아무 사용자나 1원으로 승인해 판매완료로 만들 수 있었다).
 * 이제 요청 시점에 구매자·금액·만료 시각을 저장하고, 승인은 이 값으로만 처리한다.
 *
 * 상태: PENDING(대기) → PROCESSING(이체 중) → APPROVED(이체 완료) | CANCELLED(취소) | EXPIRED(만료)
 *
 * PROCESSING은 이체를 부르기 직전에 별도 트랜잭션으로 저장한다. 이체 뒤 서버가 죽거나 DB 저장이 실패해도
 * "이체를 시도한 결제"가 남아서, 같은 결제를 다시 승인하지 못하고 정산 스케줄러가 마무리할 수 있다.
 */
@Entity
@Table(name = "payment_orders", indexes = @Index(name = "idx_payment_orders_product_status", columnList = "product_id,status"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PaymentOrder extends BaseEntity {

    public static final String PENDING = "PENDING";
    public static final String PROCESSING = "PROCESSING";
    public static final String APPROVED = "APPROVED";
    public static final String CANCELLED = "CANCELLED";
    public static final String EXPIRED = "EXPIRED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "payment_order_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "room_id", nullable = false)
    private ChatRoom room;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "buyer_id", nullable = false)
    private User buyer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "seller_id", nullable = false)
    private User seller;

    @Column(nullable = false)
    private Long amount;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** 금융망 거래 번호. 이체가 성공하면 바로 (별도 트랜잭션으로) 저장한다 */
    @Column(name = "bank_transaction_id", length = 100)
    private String bankTransactionId;

    public boolean isExpired(LocalDateTime now) {
        return now.isAfter(expiresAt);
    }

    public void approve() {
        this.status = APPROVED;
    }

    /** 이체 중 + 금융망 거래 번호 상태로 맞춘다 (정산 테스트 등에서 사용) */
    public void syncProcessing(String bankTransactionId) {
        this.status = PROCESSING;
        this.bankTransactionId = bankTransactionId;
    }

    public void cancel() {
        this.status = CANCELLED;
    }

    public void expire() {
        this.status = EXPIRED;
    }
}
