package com.twotwo.ssadagu.domain.transaction.dto;

import lombok.*;

/**
 * 결제 요청·취소 본문.
 * buyerId는 예전 프론트 호환용으로 받기만 하고 쓰지 않는다. 구매자는 roomId의 채팅방 구매자로 정한다.
 * amount는 판매자가 정한 거래 금액(네고 가격). 없으면 상품 가격을 쓴다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PaymentRequestDto {
    private Long productId;
    private Long buyerId;
    private Long roomId;
    private Long amount;
}
