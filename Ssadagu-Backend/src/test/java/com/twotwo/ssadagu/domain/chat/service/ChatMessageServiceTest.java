package com.twotwo.ssadagu.domain.chat.service;

import com.twotwo.ssadagu.domain.chat.dto.ChatMessageRequest;
import com.twotwo.ssadagu.domain.chat.entity.ChatMessage;
import com.twotwo.ssadagu.domain.chat.entity.ChatRoom;
import com.twotwo.ssadagu.domain.chat.repository.ChatMessageRepository;
import com.twotwo.ssadagu.domain.chat.repository.ChatRoomRepository;
import com.twotwo.ssadagu.domain.product.entity.Product;
import com.twotwo.ssadagu.domain.user.entity.User;
import com.twotwo.ssadagu.global.error.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessageSendingOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ChatMessageServiceTest {

    @InjectMocks
    private ChatMessageService chatMessageService;
    @Mock
    private ChatMessageRepository chatMessageRepository;
    @Mock
    private ChatRoomService chatRoomService;
    @Mock
    private ChatRoomRepository chatRoomRepository;
    @Mock
    private SimpMessageSendingOperations messagingTemplate;

    private static final Long BUYER = 2L;
    private static final Long SELLER = 1L;

    private ChatRoom room(String productStatus) {
        User seller = User.builder().id(SELLER).build();
        User buyer = User.builder().id(BUYER).build();
        Product product = Product.builder().id(100L).seller(seller).price(1000L).status(productStatus).build();
        return ChatRoom.builder().id(5L).product(product).buyer(buyer).seller(seller).build();
    }

    private ChatMessageRequest incoming(ChatMessage.MessageType type, Long ignoredClaimedSender) {
        return new ChatMessageRequest(5L, type, "hi", null, null, null, null);
    }

    @Test
    @DisplayName("보낸 사람은 로그인 사용자로 저장된다")
    void senderIsForcedToLoginUser() {
        given(chatRoomService.validateParticipant(5L, BUYER)).willReturn(room("ON_SALE"));
        given(chatMessageRepository.save(any(ChatMessage.class))).willAnswer(inv -> inv.getArgument(0));

        ChatMessage saved = chatMessageService.saveUserMessage(incoming(ChatMessage.MessageType.TALK, 999L), BUYER);

        assertThat(saved.getSenderId()).isEqualTo(BUYER);
        verify(chatRoomService).updateLastMessage(5L, "hi", true);
    }

    @Test
    @DisplayName("참여자가 아니면 메시지를 저장하지 않는다")
    void nonParticipantRejected() {
        given(chatRoomService.validateParticipant(5L, 77L))
                .willThrow(new BusinessException(com.twotwo.ssadagu.global.error.ErrorCode.ACCESS_DENIED));

        assertThatThrownBy(() -> chatMessageService.saveUserMessage(incoming(ChatMessage.MessageType.TALK, 77L), 77L))
                .isInstanceOf(BusinessException.class);
        verify(chatMessageRepository, never()).save(any());
    }

    @Test
    @DisplayName("상품이 판매완료가 아니면 결제 완료 메시지를 보낼 수 없다")
    void fakePaymentSuccessRejected() {
        given(chatRoomService.validateParticipant(5L, BUYER)).willReturn(room("TRADING"));

        assertThatThrownBy(() -> chatMessageService.saveUserMessage(incoming(ChatMessage.MessageType.PAYMENT_SUCCESS, BUYER), BUYER))
                .isInstanceOf(BusinessException.class);
        verify(chatMessageRepository, never()).save(any());
    }

    @Test
    @DisplayName("결제 요청 메시지는 거래중 상품의 판매자만 보낼 수 있다")
    void paymentRequestOnlyBySeller() {
        given(chatRoomService.validateParticipant(5L, BUYER)).willReturn(room("TRADING"));

        assertThatThrownBy(() -> chatMessageService.saveUserMessage(incoming(ChatMessage.MessageType.PAYMENT_REQUEST, BUYER), BUYER))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("SYSTEM 같은 서버 전용 종류는 사용자가 보낼 수 없다")
    void systemTypeRejected() {
        given(chatRoomService.validateParticipant(5L, SELLER)).willReturn(room("ON_SALE"));

        assertThatThrownBy(() -> chatMessageService.saveUserMessage(incoming(ChatMessage.MessageType.SYSTEM, SELLER), SELLER))
                .isInstanceOf(BusinessException.class);
    }
}
