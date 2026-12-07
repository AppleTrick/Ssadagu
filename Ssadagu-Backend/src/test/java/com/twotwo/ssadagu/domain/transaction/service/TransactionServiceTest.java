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
import com.twotwo.ssadagu.domain.transaction.repository.PaymentOrderRepository;
import com.twotwo.ssadagu.domain.transaction.repository.TransactionRepository;
import com.twotwo.ssadagu.domain.user.entity.User;
import com.twotwo.ssadagu.domain.user.repository.UserRepository;
import com.twotwo.ssadagu.global.dto.SsafyApiResponse;
import com.twotwo.ssadagu.global.error.BusinessException;
import com.twotwo.ssadagu.global.error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @InjectMocks
    private TransactionService transactionService;

    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private UserAccountRepository userAccountRepository;
    @Mock
    private ChatRoomRepository chatRoomRepository;
    @Mock
    private DemandDepositService demandDepositService;
    @Mock
    private PaymentOrderRepository paymentOrderRepository;
    @Mock
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    private User seller;
    private User buyer;
    private Product product;
    private ChatRoom room;

    @BeforeEach
    void setUp() {
        seller = User.builder().id(1L).userKey("seller-key").build();
        buyer = User.builder().id(2L).userKey("buyer-key").build();
        product = Product.builder().id(100L).seller(seller).price(10000L).status("ON_SALE").build();
        room = ChatRoom.builder().id(5L).product(product).buyer(buyer).seller(seller).build();
        // 트랜잭션 템플릿은 받은 작업을 그대로 실행
        org.mockito.Mockito.lenient().when(transactionTemplate.execute(any()))
                .thenAnswer(inv -> ((org.springframework.transaction.support.TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
    }

    private PaymentOrder currentOrder;

    private PaymentOrder pendingOrder(long amount, LocalDateTime expiresAt) {
        product.reserve();
        return currentOrder = PaymentOrder.builder().id(7L).product(product).room(room).buyer(buyer).seller(seller)
                .amount(amount).status(PaymentOrder.PENDING).expiresAt(expiresAt).build();
    }

    private void transferSucceeds() {
        SsafyApiResponse<List<Map<String, Object>>> ok = SsafyApiResponse.<List<Map<String, Object>>>builder()
                .header(SsafyApiResponse.SsafyHeader.builder().responseCode("H0000").build())
                .rec(List.of(Map.of("transactionUniqueNo", "TX12345")))
                .build();
        given(demandDepositService.updateTransfer(any(), any(), any(), any(), any(), any())).willReturn(ok);
        given(transactionRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
        given(paymentOrderRepository.markProcessing(7L)).willReturn(1);
        org.mockito.Mockito.lenient().when(paymentOrderRepository.findById(7L)).thenAnswer(inv -> Optional.of(currentOrder));
        given(userAccountRepository.findByUserId(1L)).willReturn(Optional.of(UserAccount.builder().accountNumber("333-444").build()));
        given(userAccountRepository.findByUserId(2L)).willReturn(Optional.of(UserAccount.builder().accountNumber("111-222").build()));
    }

    @Test
    @DisplayName("결제 요청: 구매자는 채팅방에서 정하고, 금액·만료 시각을 저장한다")
    void requestPayment_savesOrder() {
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(chatRoomRepository.findById(5L)).willReturn(Optional.of(room));
        given(paymentOrderRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        transactionService.requestPayment(100L, 1L, 5L, 8000L);

        ArgumentCaptor<PaymentOrder> saved = ArgumentCaptor.forClass(PaymentOrder.class);
        verify(paymentOrderRepository).save(saved.capture());
        assertThat(saved.getValue().getBuyer().getId()).isEqualTo(2L);
        assertThat(saved.getValue().getAmount()).isEqualTo(8000L);
        assertThat(saved.getValue().getExpiresAt()).isAfter(LocalDateTime.now());
        assertThat(product.getStatus()).isEqualTo("TRADING");
    }

    @Test
    @DisplayName("결제 요청: 금액을 안 보내면 상품 가격")
    void requestPayment_defaultsToProductPrice() {
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(chatRoomRepository.findById(5L)).willReturn(Optional.of(room));
        given(paymentOrderRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        PaymentOrder order = transactionService.requestPayment(100L, 1L, 5L, null);

        assertThat(order.getAmount()).isEqualTo(10000L);
    }

    @Test
    @DisplayName("결제 요청 실패: 판매자가 아님")
    void requestPayment_notSeller() {
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));

        BusinessException e = assertThrows(BusinessException.class, () -> transactionService.requestPayment(100L, 999L, 5L, null));
        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NOT_PRODUCT_SELLER);
    }

    @Test
    @DisplayName("결제 요청 실패: 다른 상품의 채팅방")
    void requestPayment_roomOfOtherProduct() {
        Product other = Product.builder().id(200L).seller(seller).price(1L).status("ON_SALE").build();
        ChatRoom otherRoom = ChatRoom.builder().id(6L).product(other).buyer(buyer).seller(seller).build();
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(chatRoomRepository.findById(6L)).willReturn(Optional.of(otherRoom));

        assertThrows(BusinessException.class, () -> transactionService.requestPayment(100L, 1L, 6L, null));
        assertThat(product.getStatus()).isEqualTo("ON_SALE");
    }

    @Test
    @DisplayName("결제 승인: 저장된 금액으로 이체하고 판매완료")
    void approvePayment_usesStoredAmount() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));
        transferSucceeds();

        TransactionResponseDto res = transactionService.approvePayment(
                TransactionRequestDto.builder().productId(100L).build(), 2L);

        verify(demandDepositService).updateTransfer(any(), any(), any(), any(), eq(8000L), eq("buyer-key"));
        assertThat(res.getAmount()).isEqualTo(8000L);
        assertThat(product.getStatus()).isEqualTo("SOLD");
        assertThat(order.getStatus()).isEqualTo(PaymentOrder.APPROVED);
    }

    @Test
    @DisplayName("결제 승인 실패: 요청받은 구매자가 아닌 사용자")
    void approvePayment_otherUser() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));

        BusinessException e = assertThrows(BusinessException.class, () -> transactionService.approvePayment(
                TransactionRequestDto.builder().productId(100L).buyerId(3L).amount(1L).build(), 3L));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        verify(demandDepositService, never()).updateTransfer(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("결제 승인 실패: 보낸 금액이 요청 금액과 다름 (1원 결제 시도)")
    void approvePayment_amountMismatch() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));

        BusinessException e = assertThrows(BusinessException.class, () -> transactionService.approvePayment(
                TransactionRequestDto.builder().productId(100L).amount(1L).build(), 2L));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_TRANSACTION_AMOUNT);
        verify(demandDepositService, never()).updateTransfer(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("결제 승인 실패: 결제 요청 만료")
    void approvePayment_expired() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().minusMinutes(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));

        BusinessException e = assertThrows(BusinessException.class, () -> transactionService.approvePayment(
                TransactionRequestDto.builder().productId(100L).build(), 2L));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_ORDER_EXPIRED);
    }

    @Test
    @DisplayName("결제 승인 실패: 금융망 거절 메시지에 계좌번호가 담기지 않는다")
    void approvePayment_bankRejected_noAccountInMessage() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));
        given(userAccountRepository.findByUserId(1L)).willReturn(Optional.of(UserAccount.builder().accountNumber("333-444").build()));
        given(userAccountRepository.findByUserId(2L)).willReturn(Optional.of(UserAccount.builder().accountNumber("111-222").build()));
        given(paymentOrderRepository.markProcessing(7L)).willReturn(1);
        given(demandDepositService.updateTransfer(any(), any(), any(), any(), any(), any())).willReturn(
                SsafyApiResponse.<List<Map<String, Object>>>builder()
                        .header(SsafyApiResponse.SsafyHeader.builder().responseCode("A1014").responseMessage("잔액 부족").build())
                        .build());

        BusinessException e = assertThrows(BusinessException.class, () -> transactionService.approvePayment(
                TransactionRequestDto.builder().productId(100L).build(), 2L));

        assertThat(e.getMessage()).contains("잔액 부족").doesNotContain("111-222").doesNotContain("333-444");
        assertThat(product.getStatus()).isEqualTo("TRADING");
        verify(paymentOrderRepository).revertToPending(7L);
    }

    @Test
    @DisplayName("결제 승인: 이체 성공 직후 금융망 거래 번호를 따로 저장한다")
    void approvePayment_recordsBankTxBeforeCompleting() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));
        transferSucceeds();

        transactionService.approvePayment(TransactionRequestDto.builder().productId(100L).build(), 2L);

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(paymentOrderRepository, demandDepositService, transactionRepository);
        inOrder.verify(paymentOrderRepository).markProcessing(7L);
        inOrder.verify(demandDepositService).updateTransfer(any(), any(), any(), any(), any(), any());
        inOrder.verify(paymentOrderRepository).recordTransferred(7L, "TX12345");
        inOrder.verify(transactionRepository).save(any());
    }

    @Test
    @DisplayName("결제 승인: 응답 대기 중 끊기면 이체 중으로 남겨 둔다 (되돌리지 않음)")
    void approvePayment_readTimeoutLeavesProcessing() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));
        given(userAccountRepository.findByUserId(1L)).willReturn(Optional.of(UserAccount.builder().accountNumber("333-444").build()));
        given(userAccountRepository.findByUserId(2L)).willReturn(Optional.of(UserAccount.builder().accountNumber("111-222").build()));
        given(paymentOrderRepository.markProcessing(7L)).willReturn(1);
        given(demandDepositService.updateTransfer(any(), any(), any(), any(), any(), any()))
                .willThrow(new org.springframework.web.client.ResourceAccessException("Read timed out",
                        new java.net.SocketTimeoutException("Read timed out")));

        BusinessException e = assertThrows(BusinessException.class, () -> transactionService.approvePayment(
                TransactionRequestDto.builder().productId(100L).build(), 2L));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_IN_PROGRESS);
        verify(paymentOrderRepository, never()).revertToPending(any());
    }

    @Test
    @DisplayName("결제 승인: 이미 이체 중인 결제가 있으면 다시 승인하지 않는다")
    void approvePayment_blockedWhileProcessing() {
        product.reserve();
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.existsByProductIdAndStatus(100L, PaymentOrder.PROCESSING)).willReturn(true);

        BusinessException e = assertThrows(BusinessException.class, () -> transactionService.approvePayment(
                TransactionRequestDto.builder().productId(100L).build(), 2L));

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_IN_PROGRESS);
        verify(demandDepositService, never()).updateTransfer(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("정산: 금융망 번호가 있는 이체 중 결제는 거래 기록·판매완료로 마무리, 없는 것은 그대로")
    void reconcile_completesOnlyTransferred() {
        PaymentOrder transferred = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        transferred.syncProcessing("TX999");
        Product other = Product.builder().id(200L).seller(seller).price(1L).status("TRADING").build();
        PaymentOrder unknown = PaymentOrder.builder().id(8L).product(other).room(room).buyer(buyer).seller(seller)
                .amount(1L).status(PaymentOrder.PROCESSING).expiresAt(LocalDateTime.now()).build();
        given(paymentOrderRepository.findByStatusAndUpdatedAtBefore(eq(PaymentOrder.PROCESSING), any()))
                .willReturn(List.of(transferred, unknown));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(transactionRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        int done = transactionService.reconcileProcessing(LocalDateTime.now());

        assertThat(done).isEqualTo(1);
        assertThat(transferred.getStatus()).isEqualTo(PaymentOrder.APPROVED);
        assertThat(product.getStatus()).isEqualTo("SOLD");
        assertThat(unknown.getStatus()).isEqualTo(PaymentOrder.PROCESSING);
        assertThat(other.getStatus()).isEqualTo("TRADING");
    }

    @Test
    @DisplayName("거래 취소: 결제 요청을 받지 않은 다른 구매자는 취소할 수 없다")
    void cancelPayment_otherBuyerOfSameProduct() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));

        assertThrows(BusinessException.class, () -> transactionService.cancelPayment(100L, 3L, 6L));
        assertThat(product.getStatus()).isEqualTo("TRADING");
        assertThat(order.getStatus()).isEqualTo(PaymentOrder.PENDING);
    }

    @Test
    @DisplayName("거래 취소: 요청 기록이 없는 예전 거래는 다른 상품 채팅방으로 취소할 수 없다")
    void cancelPayment_roomOfOtherProduct() {
        product.reserve();
        Product other = Product.builder().id(200L).seller(seller).price(1L).status("ON_SALE").build();
        User stranger = User.builder().id(3L).build();
        ChatRoom otherRoom = ChatRoom.builder().id(6L).product(other).buyer(stranger).seller(seller).build();
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.empty());
        given(chatRoomRepository.findById(6L)).willReturn(Optional.of(otherRoom));

        assertThrows(BusinessException.class, () -> transactionService.cancelPayment(100L, 3L, 6L));
        assertThat(product.getStatus()).isEqualTo("TRADING");
    }

    @Test
    @DisplayName("거래 취소: 구매자가 취소하면 결제 요청도 취소되고 판매중으로 돌아간다")
    void cancelPayment_byBuyer() {
        PaymentOrder order = pendingOrder(8000L, LocalDateTime.now().plusHours(1));
        given(productRepository.findByIdWithLock(100L)).willReturn(Optional.of(product));
        given(paymentOrderRepository.findFirstByProductIdAndStatusOrderByIdDesc(100L, PaymentOrder.PENDING)).willReturn(Optional.of(order));

        transactionService.cancelPayment(100L, 2L, 5L);

        assertThat(order.getStatus()).isEqualTo(PaymentOrder.CANCELLED);
        assertThat(product.getStatus()).isEqualTo("ON_SALE");
    }
}
