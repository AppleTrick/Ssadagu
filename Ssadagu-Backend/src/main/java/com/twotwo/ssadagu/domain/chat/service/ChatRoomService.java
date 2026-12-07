package com.twotwo.ssadagu.domain.chat.service;

import com.twotwo.ssadagu.domain.chat.dto.ChatRoomDetailResponse;
import com.twotwo.ssadagu.domain.chat.dto.ChatRoomResponseDto;
import com.twotwo.ssadagu.domain.chat.entity.ChatRoom;
import com.twotwo.ssadagu.domain.chat.repository.ChatRoomRepository;
import com.twotwo.ssadagu.domain.product.entity.Product;
import com.twotwo.ssadagu.domain.product.entity.ProductImage;
import com.twotwo.ssadagu.domain.product.repository.ProductRepository;
import com.twotwo.ssadagu.domain.user.entity.User;
import com.twotwo.ssadagu.domain.user.repository.UserRepository;
import com.twotwo.ssadagu.global.error.BusinessException;
import com.twotwo.ssadagu.global.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ChatRoomService {

    private final ChatRoomRepository chatRoomRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;

    /** 방 참여자(구매자 또는 판매자)가 아니면 ACCESS_DENIED. */
    @Transactional(readOnly = true)
    public ChatRoom validateParticipant(Long roomId, Long userId) {
        ChatRoom room = chatRoomRepository.findById(roomId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));
        if (!isParticipant(room, userId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        return room;
    }

    @Transactional(readOnly = true)
    public boolean isParticipant(Long roomId, Long userId) {
        return chatRoomRepository.findById(roomId).map(room -> isParticipant(room, userId)).orElse(false);
    }

    private boolean isParticipant(ChatRoom room, Long userId) {
        return userId != null
                && (room.getBuyer().getId().equals(userId) || room.getSeller().getId().equals(userId));
    }

    @Transactional(readOnly = true)
    public ChatRoomDetailResponse getChatRoomDetail(Long roomId, Long currentUserId) {
        ChatRoom chatRoom = validateParticipant(roomId, currentUserId);

        Product product = chatRoom.getProduct();
        User partner = chatRoom.getBuyer().getId().equals(currentUserId) ? chatRoom.getSeller() : chatRoom.getBuyer();
        List<ProductImage> images = product.getImages();
        String thumbnail = (images != null && !images.isEmpty()) ? images.get(0).getImageUrl() : null;

        return ChatRoomDetailResponse.builder()
                .roomId(chatRoom.getId())
                .product(ChatRoomDetailResponse.ProductSummary.builder()
                        .productId(product.getId())
                        .title(product.getTitle())
                        .price(product.getPrice())
                        .status(product.getStatus())
                        .imageUrl(thumbnail)
                        .build())
                .partner(ChatRoomDetailResponse.UserSummary.builder()
                        .userId(partner.getId())
                        .nickname(partner.getNickname())
                        .profileImageUrl(partner.getProfileImageUrl())
                        .build())
                .lastMessage(chatRoom.getLastMessage())
                .lastSentAt(chatRoom.getLastSentAt())
                .roomStatus(chatRoom.getRoomStatus())
                .build();
    }

    /**
     * 채팅방을 찾거나 만든다.
     * 같은 상품·구매자로 동시에 요청이 오면 uk_product_buyer 유니크 제약에 한쪽이 걸린다.
     * 그 경우 이미 만들어진 방을 다시 찾아 돌려준다 (500 대신).
     */
    @Transactional
    public ChatRoom createOrGetChatRoom(Long productId, Long buyerId) {
        return chatRoomRepository.findByProductIdAndBuyerId(productId, buyerId)
                .orElseGet(() -> {
                    Product product = productRepository.findById(productId)
                            .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));
                    if (product.getSeller().getId().equals(buyerId)) {
                        throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
                    }
                    User buyer = userRepository.findById(buyerId)
                            .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

                    ChatRoom chatRoom = ChatRoom.builder()
                            .product(product)
                            .buyer(buyer)
                            .seller(product.getSeller())
                            .unreadCountBuyer(0)
                            .unreadCountSeller(0)
                            .roomStatus("ACTIVE")
                            .build();
                    try {
                        ChatRoom saved = chatRoomRepository.saveAndFlush(chatRoom);
                        product.increaseChatCount();
                        return saved;
                    } catch (DataIntegrityViolationException e) {
                        return chatRoomRepository.findByProductIdAndBuyerId(productId, buyerId).orElseThrow(() -> e);
                    }
                });
    }

    /**
     * 마지막 메시지와 상대방의 안 읽은 수를 한 번의 UPDATE로 올린다.
     * 예전에는 읽고(+1) 다시 저장하는 방식이라 메시지가 동시에 오면 증가분이 사라질 수 있었다.
     */
    @Transactional
    public void updateLastMessage(Long roomId, String content, boolean isBuyer) {
        chatRoomRepository.updateLastMessage(roomId, content, LocalDateTime.now(), isBuyer);
    }

    @Transactional
    public void resetUnreadCount(Long roomId, Long currentUserId) {
        ChatRoom chatRoom = chatRoomRepository.findById(roomId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));
        boolean isBuyer = chatRoom.getBuyer().getId().equals(currentUserId);
        chatRoomRepository.resetUnreadCount(roomId, isBuyer);
    }

    @Transactional(readOnly = true)
    public List<ChatRoomResponseDto> getChatRoomsByUserId(Long userId) {
        return chatRoomRepository.findByBuyerIdOrSellerIdOrderByLastSentAtDesc(userId, userId).stream()
                .map(chatRoom -> ChatRoomResponseDto.from(chatRoom, userId))
                .toList();
    }

    /** 상품의 채팅방 목록은 그 상품의 판매자만 볼 수 있다. */
    @Transactional(readOnly = true)
    public List<ChatRoomResponseDto> getChatRoomsByProductId(Long productId, Long userId) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));
        if (!product.getSeller().getId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_PRODUCT_SELLER);
        }
        return chatRoomRepository.findByProductIdOrderByLastSentAtDesc(productId).stream()
                .map(chatRoom -> ChatRoomResponseDto.from(chatRoom, userId))
                .toList();
    }

    @Transactional(readOnly = true)
    public int getChatRoomCountByProductId(Long productId) {
        return chatRoomRepository.countByProductId(productId);
    }
}
