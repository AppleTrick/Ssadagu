package com.twotwo.ssadagu.domain.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.twotwo.ssadagu.domain.chat.entity.ChatMessage;

/**
 * STOMP로 들어오는 채팅 메시지.
 * 예전에는 ChatMessage 엔티티로 바로 받아서, isRead를 빼고 보내면 역직렬화가 실패했고
 * 클라이언트가 id·createdAt·isRead 같은 서버 값까지 채워 보낼 수 있었다.
 * senderId 등 그 밖의 필드는 받아도 무시한다 (보낸 사람은 연결된 로그인 사용자로 정한다).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatMessageRequest(
        Long roomId,
        ChatMessage.MessageType type,
        String content,
        String imageUrl,
        Double latitude,
        Double longitude,
        String locationName) {
}
