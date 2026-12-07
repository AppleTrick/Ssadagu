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

    /**
     * 결제 승인 (구매자가 이체 실행).
     * 구매자와 금액은 저장된 결제 요청에서 가져온다. 클라이언트가 보낸 buyerId·amount는 믿지 않고,
     * amount가 왔는데 요청 금액과 다르면 화면이 오래된 것이므로 거절한다.
     * 상품 행 잠금 안에서 처리하므로 같은 상품을 두 번 결제할 수 없다.
     */
    @Transactional
    public TransactionResponseDto approvePayment(TransactionRequestDto request, Long currentUserId) {
        Product product = productRepository.findByIdWithLock(request.getProductId())
                .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));

        if (!"TRADING".equals(product.getStatus())) {
            throw new BusinessException(ErrorCode.PRODUCT_NOT_TRADING);
        }

        PaymentOrder order = paymentOrderRepository
                .findFirstByProductIdAndStatusOrderByIdDesc(product.getId(), PaymentOrder.PENDING)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_TRADING));

        if (!order.getBuyer().getId().equals(currentUserId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        if (order.isExpired(LocalDateTime.now())) {
            // 상태 정리는 스케줄러가 한다 (여기서 바꿔도 예외로 롤백된다)
            throw new BusinessException(ErrorCode.PAYMENT_ORDER_EXPIRED);
        }
        if (request.getAmount() != null && !request.getAmount().equals(order.getAmount())) {
            throw new BusinessException(ErrorCode.INVALID_TRANSACTION_AMOUNT);
        }

        User buyer = order.getBuyer();
        User seller = order.getSeller();
        UserAccount buyerAccount = userAccountRepository.findByUserId(buyer.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));
        UserAccount sellerAccount = userAccountRepository.findByUserId(seller.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND));

        Long transferAmount = order.getAmount();
        log.info("[Transaction] 이체 요청 - 요청ID: {}, 구매자계좌: {}, 판매자계좌: {}, 금액: {}", order.getId(),
                LogMask.account(buyerAccount.getAccountNumber()), LogMask.account(sellerAccount.getAccountNumber()), transferAmount);

        SsafyApiResponse<List<Map<String, Object>>> apiResponse = demandDepositService.updateTransfer(
                sellerAccount.getAccountNumber(), "싸다구 판매대금",
                buyerAccount.getAccountNumber(), "싸다구 물품결제",
                transferAmount, buyer.getUserKey());

        if (apiResponse == null || apiResponse.getHeader() == null || !"H0000".equals(apiResponse.getHeader().getResponseCode())) {
            String code = apiResponse != null && apiResponse.getHeader() != null ? apiResponse.getHeader().getResponseCode() : "null";
            String reason = apiResponse != null && apiResponse.getHeader() != null ? apiResponse.getHeader().getResponseMessage() : "금융망 응답 없음";
            log.error("[Transaction] 금융망 거절 - 요청ID: {}, 응답코드: {}, 사유: {}", order.getId(), code, reason);
            // 화면에는 금융망 사유만 보여 준다 (예전에는 양쪽 계좌번호를 그대로 담아 보냈다)
            throw new BusinessException(ErrorCode.TRANSACTION_FAILED, "금융망 거절: " + reason);
        }

        List<Map<String, Object>> recList = apiResponse.getRec();
        String bankTransactionId = "BTX-" + System.currentTimeMillis();
        if (recList != null && !recList.isEmpty() && recList.get(0) != null && recList.get(0).get("transactionUniqueNo") != null) {
            bankTransactionId = String.valueOf(recList.get(0).get("transactionUniqueNo"));
        }

        Transaction saved = transactionRepository.save(Transaction.builder()
                .product(product)
                .buyer(buyer)
                .seller(seller)
                .amount(transferAmount)
                .paymentMethod("TRANSFER")
                .bankTransactionId(bankTransactionId)
                .status("COMPLETED")
                .build());

        order.approve();
        product.soldOut();
        log.info("[Transaction] 결제 승인 완료 - 거래ID: {}, 은행거래번호: {}", saved.getId(), bankTransactionId);
        return TransactionResponseDto.from(saved, currentUserId);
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
