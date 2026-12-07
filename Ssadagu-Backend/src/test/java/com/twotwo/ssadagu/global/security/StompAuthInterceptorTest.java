package com.twotwo.ssadagu.global.security;

import com.twotwo.ssadagu.domain.chat.service.ChatRoomService;
import com.twotwo.ssadagu.domain.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class StompAuthInterceptorTest {

    @InjectMocks
    private StompAuthInterceptor interceptor;
    @Mock
    private JwtTokenProvider jwtTokenProvider;
    @Mock
    private ChatRoomService chatRoomService;

    private UsernamePasswordAuthenticationToken login(long id) {
        CustomUserDetails details = new CustomUserDetails(User.builder().id(id).build());
        return new UsernamePasswordAuthenticationToken(details, null, List.of());
    }

    private Message<byte[]> frame(StompCommand command, String destination, UsernamePasswordAuthenticationToken user) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination(destination);
        accessor.setUser(user);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @Test
    @DisplayName("토큰 없는 CONNECT는 거부한다")
    void connectWithoutToken() {
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.CONNECT, null, null), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    @DisplayName("로그인하지 않은 SEND는 거부한다")
    void sendWithoutUser() {
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SEND, "/pub/chat/message", null), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    @DisplayName("참여하지 않은 방은 구독할 수 없다")
    void subscribeOtherRoom() {
        given(chatRoomService.isParticipant(9L, 1L)).willReturn(false);
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, "/sub/chat/room/9", login(1L)), null))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    @DisplayName("참여한 방은 구독할 수 있다")
    void subscribeOwnRoom() {
        given(chatRoomService.isParticipant(9L, 1L)).willReturn(true);
        assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, "/sub/chat/room/9", login(1L)), null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("다른 사람의 개인 채널은 구독할 수 없다")
    void subscribeOtherUserChannel() {
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, "/sub/chat/user/2", login(1L)), null))
                .isInstanceOf(MessagingException.class);
        assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, "/sub/chat/user/1", login(1L)), null))
                .doesNotThrowAnyException();
    }
}
