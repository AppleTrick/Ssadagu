package com.twotwo.ssadagu.global.security;

import com.twotwo.ssadagu.domain.chat.service.ChatRoomService;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * STOMP 연결·구독·발송을 JWT로 검사한다.
 * - CONNECT: Authorization 헤더의 토큰이 유효해야 연결된다. 연결에 사용자 정보를 붙인다.
 * - SUBSCRIBE: /sub/chat/room/{id} 는 그 방 참여자만, /sub/chat/user/{id} 는 본인만.
 * - SEND: 연결된 사용자만. 보낸 사람(senderId)은 ChatController가 이 사용자로 덮어쓴다.
 */
@Component
@RequiredArgsConstructor
public class StompAuthInterceptor implements ChannelInterceptor {

    private static final Pattern ROOM_TOPIC = Pattern.compile("^/sub/chat/room/(\\d+)$");
    private static final Pattern USER_TOPIC = Pattern.compile("^/sub/chat/user/(\\d+)$");

    private final JwtTokenProvider jwtTokenProvider;
    private final ChatRoomService chatRoomService;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();

        if (command == StompCommand.CONNECT) {
            String header = accessor.getFirstNativeHeader("Authorization");
            String token = (header != null && header.startsWith("Bearer ")) ? header.substring(7) : null;
            if (token == null || !jwtTokenProvider.validateToken(token)) {
                throw new MessagingException("인증되지 않은 연결입니다.");
            }
            accessor.setUser(jwtTokenProvider.getAuthentication(token));
            return message;
        }

        if (command == StompCommand.SUBSCRIBE || command == StompCommand.SEND) {
            Long userId = userIdOf(accessor.getUser());
            if (userId == null) {
                throw new MessagingException("인증되지 않은 요청입니다.");
            }
            if (command == StompCommand.SUBSCRIBE) {
                checkSubscription(accessor.getDestination(), userId);
            }
        }
        return message;
    }

    private void checkSubscription(String destination, Long userId) {
        if (destination == null) {
            throw new MessagingException("구독 경로가 없습니다.");
        }
        Matcher room = ROOM_TOPIC.matcher(destination);
        if (room.matches()) {
            if (!chatRoomService.isParticipant(Long.valueOf(room.group(1)), userId)) {
                throw new MessagingException("채팅방 참여자가 아닙니다.");
            }
            return;
        }
        Matcher user = USER_TOPIC.matcher(destination);
        if (user.matches()) {
            if (!Long.valueOf(user.group(1)).equals(userId)) {
                throw new MessagingException("본인 채널만 구독할 수 있습니다.");
            }
            return;
        }
        throw new MessagingException("허용되지 않은 구독 경로입니다.");
    }

    /** STOMP 세션에 붙은 사용자에서 id를 꺼낸다. */
    public static Long userIdOf(Principal principal) {
        if (principal instanceof Authentication auth && auth.getPrincipal() instanceof CustomUserDetails details) {
            return details.getUser().getId();
        }
        return null;
    }
}
