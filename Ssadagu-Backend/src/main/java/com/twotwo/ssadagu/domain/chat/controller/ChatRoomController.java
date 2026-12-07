package com.twotwo.ssadagu.domain.chat.controller;

import com.twotwo.ssadagu.domain.chat.dto.ChatRoomCreateResponse;
import com.twotwo.ssadagu.domain.chat.dto.ChatRoomDetailResponse;
import com.twotwo.ssadagu.domain.chat.dto.ChatRoomRequest;
import com.twotwo.ssadagu.domain.chat.dto.ChatRoomResponseDto;
import com.twotwo.ssadagu.domain.chat.entity.ChatMessage;
import com.twotwo.ssadagu.domain.chat.entity.ChatRoom;
import com.twotwo.ssadagu.domain.chat.service.ChatMessageService;
import com.twotwo.ssadagu.domain.chat.service.ChatRoomService;
import com.twotwo.ssadagu.global.error.BusinessException;
import com.twotwo.ssadagu.global.error.ErrorCode;
import com.twotwo.ssadagu.global.security.CustomUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 채팅방 REST API.
 * 모든 요청은 로그인 사용자 기준으로 처리하고, 방 단위 요청은 참여자(구매자·판매자)만 허용한다.
 * 예전 프론트가 보내는 userId 쿼리 파라미터는 받기만 하고 쓰지 않는다 (다른 사람 id를 넣어도 내 것만 보인다).
 */
@Tag(name = "ChatRoom", description = "채팅방 관리 API")
@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
public class ChatRoomController {

    private final ChatRoomService chatRoomService;
    private final ChatMessageService chatMessageService;

    @Operation(summary = "채팅방 생성 또는 조회", description = "로그인 사용자를 구매자로 하는 채팅방을 만들고, 이미 있으면 그 방을 반환합니다.")
    @PostMapping("/rooms")
    public ResponseEntity<ChatRoomCreateResponse> createRoom(
            @RequestBody ChatRoomRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        ChatRoom chatRoom = chatRoomService.createOrGetChatRoom(request.getProductId(), currentUserId(userDetails));
        return ResponseEntity.ok(ChatRoomCreateResponse.from(chatRoom));
    }

    @Operation(summary = "채팅방 상세 조회", description = "채팅방 정보 및 상품 정보, 대화 상대방 정보를 반환합니다.")
    @GetMapping("/rooms/{roomId}")
    public ResponseEntity<ChatRoomDetailResponse> getRoomDetail(
            @PathVariable Long roomId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        Long userId = currentUserId(userDetails);
        chatRoomService.validateParticipant(roomId, userId);
        return ResponseEntity.ok(chatRoomService.getChatRoomDetail(roomId, userId));
    }

    @Operation(summary = "채팅 내역 조회 (커서 기반 페이지네이션)",
            description = "cursor 없으면 최신 30개, cursor(messageId) 있으면 해당 id 이전 메시지를 size개 반환")
    @GetMapping("/rooms/{roomId}/messages")
    public ResponseEntity<List<ChatMessage>> getChatHistory(
            @PathVariable Long roomId,
            @RequestParam(required = false) Long cursor,
            @RequestParam(defaultValue = "30") int size,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        chatRoomService.validateParticipant(roomId, currentUserId(userDetails));
        int safeSize = Math.min(Math.max(size, 1), 100);
        List<ChatMessage> messages = cursor == null
                ? chatMessageService.getLatestMessages(roomId)
                : chatMessageService.getMessagesByCursor(roomId, cursor, safeSize);
        return ResponseEntity.ok(messages);
    }

    @Operation(summary = "읽음 처리", description = "해당 채팅방의 모든 메시지를 읽음 처리합니다.")
    @PatchMapping("/rooms/{roomId}/read")
    public ResponseEntity<Map<String, Object>> markAsRead(
            @PathVariable Long roomId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        Long userId = currentUserId(userDetails);
        chatRoomService.validateParticipant(roomId, userId);
        int count = chatMessageService.markAsRead(roomId, userId);
        chatRoomService.resetUnreadCount(roomId, userId);
        return ResponseEntity.ok(Map.of("updated", count));
    }

    @Operation(summary = "내 채팅방 목록 조회", description = "내가 참여 중인 모든 채팅방 목록을 최신 메시지 순으로 조회합니다.")
    @GetMapping("/rooms/user")
    public ResponseEntity<List<ChatRoomResponseDto>> getChatRoomsByUser(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(chatRoomService.getChatRoomsByUserId(currentUserId(userDetails)));
    }

    @Operation(summary = "상품별 채팅방 목록 조회", description = "내가 판매자인 상품의 채팅방 목록을 조회합니다.")
    @GetMapping("/products/{productId}/rooms")
    public ResponseEntity<List<ChatRoomResponseDto>> getChatRoomsByProduct(
            @PathVariable Long productId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(chatRoomService.getChatRoomsByProductId(productId, currentUserId(userDetails)));
    }

    @Operation(summary = "상품별 채팅방 개수 조회", description = "특정 상품에 생성된 모든 채팅방 개수를 반환합니다.")
    @GetMapping("/products/{productId}/rooms/count")
    public ResponseEntity<Integer> getChatRoomCountByProduct(@PathVariable Long productId) {
        return ResponseEntity.ok(chatRoomService.getChatRoomCountByProductId(productId));
    }

    private Long currentUserId(CustomUserDetails userDetails) {
        if (userDetails == null || userDetails.getUser() == null) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        return userDetails.getUser().getId();
    }
}
