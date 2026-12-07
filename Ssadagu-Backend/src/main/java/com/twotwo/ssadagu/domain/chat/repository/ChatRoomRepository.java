package com.twotwo.ssadagu.domain.chat.repository;

import com.twotwo.ssadagu.domain.chat.entity.ChatRoom;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ChatRoomRepository extends JpaRepository<ChatRoom, Long> {
    Optional<ChatRoom> findByProductIdAndBuyerId(Long productId, Long buyerId);

    @EntityGraph(attributePaths = {"product", "buyer", "seller"})
    List<ChatRoom> findByBuyerIdOrSellerIdOrderByLastSentAtDesc(Long buyerId, Long sellerId);

    @EntityGraph(attributePaths = {"product", "buyer", "seller"})
    List<ChatRoom> findByProductIdOrderByLastSentAtDesc(Long productId);

    int countByProductId(Long productId);

    @Query("SELECT cr.product.id, COUNT(cr) FROM ChatRoom cr WHERE cr.product.id IN :productIds GROUP BY cr.product.id")
    List<Object[]> countByProductIds(@Param("productIds") List<Long> productIds);

    /** 마지막 메시지 갱신 + 받는 쪽 안 읽은 수 +1 을 한 문장으로 (동시 메시지에도 증가분이 사라지지 않음) */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE ChatRoom c SET c.lastMessage = :content, c.lastSentAt = :now, "
            + "c.unreadCountSeller = c.unreadCountSeller + (CASE WHEN :senderIsBuyer = true THEN 1 ELSE 0 END), "
            + "c.unreadCountBuyer = c.unreadCountBuyer + (CASE WHEN :senderIsBuyer = true THEN 0 ELSE 1 END) "
            + "WHERE c.id = :roomId")
    int updateLastMessage(@Param("roomId") Long roomId, @Param("content") String content,
                          @Param("now") LocalDateTime now, @Param("senderIsBuyer") boolean senderIsBuyer);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE ChatRoom c SET "
            + "c.unreadCountBuyer = (CASE WHEN :isBuyer = true THEN 0 ELSE c.unreadCountBuyer END), "
            + "c.unreadCountSeller = (CASE WHEN :isBuyer = true THEN c.unreadCountSeller ELSE 0 END) "
            + "WHERE c.id = :roomId")
    int resetUnreadCount(@Param("roomId") Long roomId, @Param("isBuyer") boolean isBuyer);
}
