package com.twotwo.ssadagu.domain.transaction.service;

import com.twotwo.ssadagu.domain.account.entity.UserAccount;
import com.twotwo.ssadagu.domain.account.repository.UserAccountRepository;
import com.twotwo.ssadagu.domain.chat.entity.ChatRoom;
import com.twotwo.ssadagu.domain.chat.repository.ChatRoomRepository;
import com.twotwo.ssadagu.domain.demanddeposit.service.DemandDepositService;
import com.twotwo.ssadagu.domain.product.entity.Product;
import com.twotwo.ssadagu.domain.product.repository.ProductRepository;
import com.twotwo.ssadagu.domain.transaction.dto.TransactionRequestDto;
import com.twotwo.ssadagu.domain.transaction.dto.TransactionResponseDto;
import com.twotwo.ssadagu.domain.transaction.entity.PaymentOrder;
import com.twotwo.ssadagu.domain.transaction.entity.Transaction;
import com.twotwo.ssadagu.domain.transaction.repository.PaymentOrderRepository;
import com.twotwo.ssadagu.domain.transaction.repository.TransactionRepository;
import com.twotwo.ssadagu.domain.user.entity.User;
import com.twotwo.ssadagu.domain.user.repository.UserRepository;
import com.twotwo.ssadagu.global.dto.SsafyApiResponse;
import com.twotwo.ssadagu.global.error.BusinessException;
import com.twotwo.ssadagu.global.error.ErrorCode;
import com.twotwo.ssadagu.global.util.LogMask;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;

import java.net.ConnectException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final UserAccountRepository userAccountRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final DemandDepositService demandDepositService;
    private final PaymentOrderRepository paymentOrderRepository;
    private final TransactionTemplate transactionTemplate;

    /** 결제 요청이 유효한 시간. 지나면 스케줄러가 만료 처리하고 상품을 판매중으로 되돌린다. */
    static final Duration PAYMENT_ORDER_TTL = Duration.ofHours(24);

    /**
     * 결제 요청 (판매자가 채팅방 구매자에게).
     * 구매자는 요청 본문이 아니라 채팅방에서 정하고, 금액과 만료 시각을 저장해 둔다.
     *
     * @param amount 판매자가 정한 거래 금액. null이면 상품 가격
     */
    @Transactional
    public PaymentOrder requestPayment(Long productId, Long sellerId, Long roomId, Long amount) {
        Product product = productRepository.findByIdWithLock(productId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));

        if (!product.getSeller().getId().equals(sellerId)) {
            throw new BusinessException(ErrorCode.NOT_PRODUCT_SELLER);
        }
        if (!"ON_SALE".equals(product.getStatus()) && !"RESERVED".equals(product.getStatus())) {
            throw new BusinessException(ErrorCode.PRODUCT_ALREADY_TRADING);
        }

        ChatRoom room = roomOf(product, roomId);
        long finalAmount = amount != null ? amount : product.getPrice();
        if (finalAmount <= 0) {
            throw new BusinessException(ErrorCode.INVALID_TRANSACTION_AMOUNT);
        }

        PaymentOrder order = paymentOrderRepository.save(PaymentOrder.builder()
                .product(product)
                .room(room)
                .buyer(room.getBuyer())
                .seller(product.getSeller())
                .amount(finalAmount)
                .status(PaymentOrder.PENDING)
                .expiresAt(LocalDateTime.now().plus(PAYMENT_ORDER_TTL))
                .build());

        product.reserve();
        log.info("[Transaction] 결제 요청 - 상품ID: {}, 요청ID: {}, 금액: {}", productId, order.getId(), finalAmount);
        return order;
    }

    /** 이체에 필요한 값. 1단계(검사)에서 만들어 잠금 밖으로 가지고 나온다 */
    record PreparedTransfer(Long orderId, Long productId, Long amount,
                            String buyerAccountNo, String sellerAccountNo, String buyerUserKey) {
    }

    /**
     * 결제 승인 (구매자가 이체 실행). 세 단계로 나눈다.
     *
     * 1. 상품을 잠그고 검사한 뒤 결제 요청을 "이체 중"(PROCESSING)으로 커밋한다.
     *    구매자·금액은 저장된 결제 요청 값만 쓰고, 클라이언트가 보낸 amount가 다르면 거절한다.
     * 2. 잠금 없이 금융망 이체를 부른다. (예전에는 상품 잠금을 쥔 채 응답을 최대 30초 기다렸다)
     *    이체 중인 결제는 다시 승인·취소·만료되지 않으므로 잠금이 없어도 두 번 이체되지 않는다.
     * 3. 금융망 거래 번호를 바로 커밋하고, 상품을 다시 잠가 거래 기록·판매완료로 마무리한다.
     *    3단계가 실패해도 거래 번호가 남아 있어 정산 스케줄러가 마무리한다.
     */
    public TransactionResponseDto approvePayment(TransactionRequestDto request, Long currentUserId) {
        PreparedTransfer prepared = transactionTemplate.execute(status -> prepareTransfer(request, currentUserId));

        String bankTransactionId = transfer(prepared);

        transactionTemplate.execute(status -> paymentOrderRepository.recordTransferred(prepared.orderId(), bankTransactionId));
        // 응답 DTO도 이 트랜잭션 안에서 만든다 (밖에서는 구매자·판매자 지연 로딩이 안 된다)
        TransactionResponseDto response = transactionTemplate.execute(status -> {
            Product product = productRepository.findByIdWithLock(prepared.productId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));
            PaymentOrder order = paymentOrderRepository.findById(prepared.orderId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.TRANSACTION_NOT_FOUND));
            return TransactionResponseDto.from(complete(order, product, bankTransactionId), currentUserId);
        });
        log.info("[Transaction] 결제 승인 완료 - 요청ID: {}, 은행거래번호: {}", prepared.orderId(), bankTransactionId);
        return response;
    }

    /** 1단계: 상품 잠금 안에서 검사하고 결제 요청을 이체 중으로 바꾼다 */
    private PreparedTransfer prepareTransfer(TransactionRequestDto request, Long currentUserId) {
        Product product = productRepository.findByIdWithLock(request.getProductId())
                .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));

        if (!"TRADING".equals(product.getStatus())) {
            throw new BusinessException(ErrorCode.PRODUCT_NOT_TRADING);
        }
        if (paymentOrderRepository.existsByProductIdAndStatus(product.getId(), PaymentOrder.PROCESSING)) {
            throw new BusinessException(ErrorCode.PAYMENT_IN_PROGRESS);
        }

        PaymentOrder order = paymentOrderRepository
                .findFirstByProductIdAndStatusOrderByIdDesc(product.getId(), PaymentOrder.PENDING)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_TRADING));

        if (!order.getBuyer().getId().equals(currentUserId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        if (order.isExpired(LocalDateTime.now())) {
            // 상태 정리는 스케줄러가 한다
            throw new BusinessException(ErrorCode.PAYMENT_ORDER_EXPIRED);
        }
        if (request.getAmount() != null && !request.getAmount().equals(order.getAmount())) {
            throw new BusinessException(ErrorCode.INVALID_TRANSACTION_AMOUNT);
        }

        User buyer = order.getBuyer();
        UserAccount buyerAccount = userAccountRepository.findByUserId(buyer.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));
        UserAccount sellerAccount = userAccountRepository.findByUserId(order.getSeller().getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        // 필요한 값을 먼저 꺼내 둔다 (아래 상태 변경 쿼리가 영속성 컨텍스트를 비워 지연 로딩이 끊긴다)
        PreparedTransfer prepared = new PreparedTransfer(order.getId(), product.getId(), order.getAmount(),
                buyerAccount.getAccountNumber(), sellerAccount.getAccountNumber(), buyer.getUserKey());

        if (paymentOrderRepository.markProcessing(order.getId()) != 1) {
            throw new BusinessException(ErrorCode.PAYMENT_IN_PROGRESS);
        }
        log.info("[Transaction] 이체 요청 - 요청ID: {}, 구매자계좌: {}, 판매자계좌: {}, 금액: {}", prepared.orderId(),
                LogMask.account(prepared.buyerAccountNo()), LogMask.account(prepared.sellerAccountNo()), prepared.amount());
        return prepared;
    }

    /** 2단계: 잠금 없이 이체. 성공하면 금융망 거래 번호, 확실히 안 됐으면 결제 요청을 대기로 되돌리고 예외 */
    private String transfer(PreparedTransfer t) {
        SsafyApiResponse<List<Map<String, Object>>> apiResponse;
        try {
            apiResponse = demandDepositService.updateTransfer(
                    t.sellerAccountNo(), "싸다구 판매대금",
                    t.buyerAccountNo(), "싸다구 물품결제",
                    t.amount(), t.buyerUserKey());
        } catch (HttpStatusCodeException e) {
            // 금융망이 응답을 줬다 = 이체가 거절됐다. 다시 시도할 수 있게 되돌린다
            revertToPending(t.orderId());
            log.error("[Transaction] 금융망 오류 응답 - 요청ID: {}, HTTP {}", t.orderId(), e.getStatusCode().value());
            throw new BusinessException(ErrorCode.TRANSACTION_FAILED, "금융망 거절: HTTP " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            if (e.getCause() instanceof ConnectException) {
                // 연결 자체가 안 됨 = 요청이 금융망에 가지 않았다
                revertToPending(t.orderId());
                throw new BusinessException(ErrorCode.TRANSACTION_FAILED, "금융망에 연결할 수 없습니다.");
            }
            // 응답 대기 중 끊김 = 이체됐는지 알 수 없다. 이체 중으로 남겨 두고 정산 스케줄러·운영자가 확인한다
            log.error("[Transaction] 이체 결과 불명 - 요청ID: {} (수동 확인 필요)", t.orderId(), e);
            throw new BusinessException(ErrorCode.PAYMENT_IN_PROGRESS);
        }

        if (apiResponse == null || apiResponse.getHeader() == null || !"H0000".equals(apiResponse.getHeader().getResponseCode())) {
            String code = apiResponse != null && apiResponse.getHeader() != null ? apiResponse.getHeader().getResponseCode() : "null";
            String reason = apiResponse != null && apiResponse.getHeader() != null ? apiResponse.getHeader().getResponseMessage() : "금융망 응답 없음";
            log.error("[Transaction] 금융망 거절 - 요청ID: {}, 응답코드: {}, 사유: {}", t.orderId(), code, reason);
            revertToPending(t.orderId());
            // 화면에는 금융망 사유만 보여 준다 (예전에는 양쪽 계좌번호를 그대로 담아 보냈다)
            throw new BusinessException(ErrorCode.TRANSACTION_FAILED, "금융망 거절: " + reason);
        }
        return bankTransactionIdOf(apiResponse, t.orderId());
    }

    private void revertToPending(Long orderId) {
        transactionTemplate.execute(status -> paymentOrderRepository.revertToPending(orderId));
    }

    /** 이체가 끝난 결제를 거래 기록·판매완료로 마무리한다. 정산 스케줄러도 같은 방법으로 마무리한다 */
    Transaction complete(PaymentOrder order, Product product, String bankTransactionId) {
        Transaction saved = transactionRepository.save(Transaction.builder()
                .product(product)
                .buyer(order.getBuyer())
                .seller(order.getSeller())
                .amount(order.getAmount())
                .paymentMethod("TRANSFER")
                .bankTransactionId(bankTransactionId)
                .status("COMPLETED")
                .build());
        order.approve();
        product.soldOut();
        return saved;
    }

    /**
     * 정산: 이체는 성공했는데(금융망 거래 번호가 있음) 마무리 저장이 안 된 결제를 끝낸다.
     * 번호가 없는 것은 이체 여부를 알 수 없으므로 건드리지 않고 경고만 남긴다.
     *
     * @return 마무리한 건수
     */
    @Transactional
    public int reconcileProcessing(LocalDateTime staleBefore) {
        int completed = 0;
        for (PaymentOrder stale : paymentOrderRepository.findByStatusAndUpdatedAtBefore(PaymentOrder.PROCESSING, staleBefore)) {
            if (stale.getBankTransactionId() == null) {
                log.warn("[Reconcile] 이체 결과를 알 수 없는 결제 - 요청ID: {}, 상품ID: {} (금융망 거래 내역으로 확인 필요)",
                        stale.getId(), stale.getProduct().getId());
                continue;
            }
            Product product = productRepository.findByIdWithLock(stale.getProduct().getId()).orElse(null);
            if (product == null || transactionRepository.existsByProductId(product.getId())) {
                stale.approve();
                continue;
            }
            complete(stale, product, stale.getBankTransactionId());
            completed++;
            log.info("[Reconcile] 결제 마무리 - 요청ID: {}, 은행거래번호: {}", stale.getId(), stale.getBankTransactionId());
        }
        return completed;
    }

    private String bankTransactionIdOf(SsafyApiResponse<List<Map<String, Object>>> apiResponse, Long orderId) {
        List<Map<String, Object>> recList = apiResponse.getRec();
        if (recList != null && !recList.isEmpty() && recList.get(0) != null && recList.get(0).get("transactionUniqueNo") != null) {
            return String.valueOf(recList.get(0).get("transactionUniqueNo"));
        }
        // 번호를 안 주면 결제 요청 번호로 만든다 (시간 기반이면 같은 밀리초에 겹칠 수 있다)
        return "SSADAGU-" + orderId;
    }

    /**
     * 거래 취소 (결제 전). 판매자 또는 결제 요청을 받은 구매자만 취소할 수 있다.
     * 예전에는 roomId만 보고 그 방 구매자면 취소를 허용해서, 같은 상품에 채팅만 건 다른 사람도
     * 남의 거래를 취소할 수 있었다.
     */
    @Transactional
    public void cancelPayment(Long productId, Long currentUserId, Long roomId) {
        Product product = productRepository.findByIdWithLock(productId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));

        if (!"TRADING".equals(product.getStatus())) {
            throw new BusinessException(ErrorCode.PRODUCT_NOT_TRADING);
        }
        // 이체 중인 결제는 취소할 수 없다 (돈이 이미 옮겨졌을 수 있다)
        if (paymentOrderRepository.existsByProductIdAndStatus(productId, PaymentOrder.PROCESSING)) {
            throw new BusinessException(ErrorCode.PAYMENT_IN_PROGRESS);
        }

        PaymentOrder order = paymentOrderRepository
                .findFirstByProductIdAndStatusOrderByIdDesc(productId, PaymentOrder.PENDING)
                .orElse(null);
        boolean isSeller = product.getSeller().getId().equals(currentUserId);
        boolean isBuyer = order != null
                ? order.getBuyer().getId().equals(currentUserId)
                // 이 기능 이전에 거래중이 된 상품은 결제 요청 기록이 없다. 그때는 이 상품의 채팅방 구매자로 판단한다
                : roomOf(product, roomId).getBuyer().getId().equals(currentUserId);
        if (!isSeller && !isBuyer) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }

        if (order != null) {
            order.cancel();
        }
        product.cancelReservation();
        log.info("[Transaction] 거래 취소 완료 - 상품ID: {}, 요청자: {}", productId, currentUserId);
    }

    private ChatRoom roomOf(Product product, Long roomId) {
        if (roomId == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        ChatRoom room = chatRoomRepository.findById(roomId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));
        if (!room.getProduct().getId().equals(product.getId())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return room;
    }

    /**
     * 거래 내역 조회 (FR-PAY-06)
     */
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<TransactionResponseDto> getTransactionHistory(Long userId, String type, org.springframework.data.domain.Pageable pageable) {
        org.springframework.data.domain.Page<com.twotwo.ssadagu.domain.transaction.entity.Transaction> transactions;
        if ("BUY".equalsIgnoreCase(type)) {
            transactions = transactionRepository.findByBuyerId(userId, pageable);
        } else if ("SELL".equalsIgnoreCase(type)) {
            transactions = transactionRepository.findBySellerId(userId, pageable);
        } else {
            transactions = transactionRepository.findByUserId(userId, pageable);
        }

        return transactions.map(t -> TransactionResponseDto.from(t, userId));
    }
}
