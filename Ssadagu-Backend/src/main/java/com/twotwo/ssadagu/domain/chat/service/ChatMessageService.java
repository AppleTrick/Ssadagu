package com.twotwo.ssadagu.domain.chat.service;

import com.twotwo.ssadagu.domain.chat.dto.ChatMessageRequest;
import com.twotwo.ssadagu.domain.chat.entity.ChatMessage;
import com.twotwo.ssadagu.domain.chat.entity.ChatRoom;
import com.twotwo.ssadagu.domain.chat.repository.ChatMessageRepository;
import com.twotwo.ssadagu.domain.chat.repository.ChatRoomRepository;
import com.twotwo.ssadagu.global.error.BusinessException;
import com.twotwo.ssadagu.global.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatMessageService {

    private final ChatMessageRepository chatMessageRepository;
    private final ChatRoomService chatRoomService;
    private final ChatRoomRepository chatRoomRepository;
    private final SimpMessageSendingOperations messagingTemplate;

    private static final int DEFAULT_PAGE_SIZE = 30;
    private static final int MAX_CONTENT_LENGTH = 2000;

    /** 사용자가 직접 보낼 수 있는 메시지 종류. ENTER·LEAVE·SYSTEM은 서버만 만든다. */
    private static final Set<ChatMessage.MessageType> USER_TYPES = EnumSet.of(
            ChatMessage.MessageType.TALK, ChatMessage.MessageType.IMAGE, ChatMessage.MessageType.MAP,
            ChatMessage.MessageType.PAYMENT_REQUEST, ChatMessage.MessageType.PAYMENT_SUCCESS,
            ChatMessage.MessageType.PAYMENT_FAIL);

    /**
     * 사용자가 STOMP로 보낸 메시지를 검사해 저장·전송한다.
     * - 보낸 사람은 로그인 사용자로 고정 (클라이언트 senderId 무시)
     * - 방 참여자만 보낼 수 있다
     * - 결제 메시지는 상품 상태와 맞아야 한다. 예전에는 아무나 "결제 완료" 말풍선을 만들 수 있었다.
     *   PAYMENT_REQUEST: 판매자이고 상품이 거래중(TRADING)
     *   PAYMENT_SUCCESS: 상품이 판매완료(SOLD)
     */
    @Transactional
    public ChatMessage saveUserMessage(ChatMessageRequest incoming, Long senderId) {
        ChatRoom room = chatRoomService.validateParticipant(incoming.roomId(), senderId);
        ChatMessage.MessageType type = incoming.type() == null ? ChatMessage.MessageType.TALK : incoming.type();
        if (!USER_TYPES.contains(type)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        String status = room.getProduct().getStatus();
        if (type == ChatMessage.MessageType.PAYMENT_REQUEST
                && (!room.getSeller().getId().equals(senderId) || !"TRADING".equals(status))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (type == ChatMessage.MessageType.PAYMENT_SUCCESS && !"SOLD".equals(status)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (incoming.content() != null && incoming.content().length() > MAX_CONTENT_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }

        ChatMessage message = ChatMessage.builder()
                .roomId(room.getId())
                .senderId(senderId)
                .content(incoming.content())
                .type(type)
                .imageUrl(incoming.imageUrl())
                .latitude(incoming.latitude())
                .longitude(incoming.longitude())
                .locationName(incoming.locationName())
                .createdAt(LocalDateTime.now())
                .build();
        return persistAndBroadcast(message, room, room.getBuyer().getId().equals(senderId));
    }

    /** 서버가 만드는 시스템 메시지 (보낸 사람 없음) */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ChatMessage sendSystemMessage(Long roomId, String content, ChatMessage.MessageType type) {
        ChatRoom room = chatRoomRepository.findById(roomId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));
        ChatMessage sysMsg = ChatMessage.builder()
                .roomId(roomId)
                .content(content)
                .type(type)
                .createdAt(LocalDateTime.now())
                .build();
        return persistAndBroadcast(sysMsg, room, false);
    }

    private ChatMessage persistAndBroadcast(ChatMessage message, ChatRoom room, boolean senderIsBuyer) {
        Long buyerId = room.getBuyer().getId();
        Long sellerId = room.getSeller().getId();
        ChatMessage saved = chatMessageRepository.save(message);

        chatRoomService.updateLastMessage(room.getId(), previewOf(saved), senderIsBuyer);

        // 방 구독자 + 구매자·판매자 개인 채널로 전송
        try {
            messagingTemplate.convertAndSend("/sub/chat/room/" + saved.getRoomId(), saved);
            messagingTemplate.convertAndSend("/sub/chat/user/" + buyerId, saved);
            messagingTemplate.convertAndSend("/sub/chat/user/" + sellerId, saved);
        } catch (Exception e) {
            log.error("[WebSocket] 메시지 전송 실패 roomId={}", saved.getRoomId(), e);
        }
        return saved;
    }

    private String previewOf(ChatMessage m) {
        return switch (m.getType()) {
            case IMAGE -> "(사진)";
            case MAP -> "(지도)";
            case PAYMENT_REQUEST -> "(결제 요청)";
            case PAYMENT_SUCCESS -> "(결제 완료)";
            case PAYMENT_FAIL -> "(결제 취소)";
            default -> m.getContent();
        };
    }

    /** 최신 메시지 N개 조회 (채팅방 최초 진입 시) */
    @Transactional(readOnly = true)
    public List<ChatMessage> getLatestMessages(Long roomId) {
        return chatMessageRepository.findLatestByRoomId(roomId, PageRequest.of(0, DEFAULT_PAGE_SIZE));
    }

    /** 커서 기반 이전 메시지 조회 (위로 스크롤 시) */
    @Transactional(readOnly = true)
    public List<ChatMessage> getMessagesByCursor(Long roomId, Long cursorId, int size) {
        return chatMessageRepository.findByRoomIdBeforeCursor(roomId, cursorId, PageRequest.of(0, size));
    }

    /** 읽음 처리 - 상대가 보낸 메시지만 읽음으로 바꾼다 (내가 보낸 메시지를 내가 읽음 처리하지 않도록) */
    @Transactional
    public int markAsRead(Long roomId, Long readerId) {
        return chatMessageRepository.markAllAsRead(roomId, readerId);
    }
}
