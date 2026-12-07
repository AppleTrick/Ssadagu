package com.twotwo.ssadagu.domain.chat.dto;

import com.twotwo.ssadagu.domain.chat.entity.ChatMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ChatMessageRequestTest {

    @Test
    @DisplayName("isRead 없이 보내도, 모르는 필드(senderId)를 보내도 읽힌다")
    void readsFrontendPayload() {
        String json = "{\"roomId\":3,\"senderId\":99,\"content\":\"안녕\",\"type\":\"TALK\"}";
        ChatMessageRequest req = JsonMapper.builder().build().readValue(json, ChatMessageRequest.class);
        assertThat(req.roomId()).isEqualTo(3L);
        assertThat(req.type()).isEqualTo(ChatMessage.MessageType.TALK);
        assertThat(req.content()).isEqualTo("안녕");
    }
}
