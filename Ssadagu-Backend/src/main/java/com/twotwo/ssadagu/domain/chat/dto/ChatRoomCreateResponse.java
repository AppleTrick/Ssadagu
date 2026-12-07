package com.twotwo.ssadagu.domain.chat.dto;

import com.twotwo.ssadagu.domain.chat.entity.ChatRoom;

/**
 * 채팅방 생성 응답.
 * 예전에는 ChatRoom 엔티티를 그대로 돌려줘서 구매자·판매자 User 엔티티(비밀번호 해시, 금융망 userKey 포함)가
 * 응답에 실릴 수 있었다. 프론트가 쓰는 id만 담는다. (id와 roomId는 같은 값, 프론트 호환용)
 */
public record ChatRoomCreateResponse(Long id, Long roomId, Long productId, Long buyerId, Long sellerId) {

    public static ChatRoomCreateResponse from(ChatRoom room) {
        return new ChatRoomCreateResponse(
                room.getId(), room.getId(),
                room.getProduct().getId(), room.getBuyer().getId(), room.getSeller().getId());
    }
}
