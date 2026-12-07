package com.twotwo.ssadagu.domain.chat.controller;

import com.twotwo.ssadagu.domain.chat.dto.ChatMessageRequest;
import com.twotwo.ssadagu.domain.chat.service.ChatMessageService;
import com.twotwo.ssadagu.global.security.StompAuthInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.stereotype.Controller;

import java.security.Principal;

@Controller
@RequiredArgsConstructor
public class ChatController {

    private final ChatMessageService chatMessageService;

    /** 보낸 사람은 클라이언트가 보낸 senderId가 아니라 연결에 붙은 로그인 사용자로 정한다. */
    @MessageMapping("/chat/message")
    public void message(ChatMessageRequest message, Principal principal) {
        Long userId = StompAuthInterceptor.userIdOf(principal);
        if (userId == null) {
            throw new MessagingException("인증되지 않은 요청입니다.");
        }
        chatMessageService.saveUserMessage(message, userId);
    }
}
