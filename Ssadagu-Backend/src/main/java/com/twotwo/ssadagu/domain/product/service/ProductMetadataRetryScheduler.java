package com.twotwo.ssadagu.domain.product.service;

import com.twotwo.ssadagu.domain.product.entity.Product;
import com.twotwo.ssadagu.domain.product.entity.ProductImage;
import com.twotwo.ssadagu.domain.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 메타데이터가 비어 있는 상품을 다시 채운다.
 *
 * 등록 직후 비동기로 한 번만 시도해서, LLM이 429·타임아웃으로 실패하면 그 상품은
 * 브랜드·제품명·별칭이 비어 AI 검색에서 사실상 빠졌다. 10분마다 최근 7일 상품 중
 * 비어 있는 것을 20개씩 다시 시도한다 (LLM 호출량을 넘치지 않게 제한).
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.metadata.retry.enabled", havingValue = "true", matchIfMissing = true)
public class ProductMetadataRetryScheduler {

    private final ProductRepository productRepository;
    private final ProductMetadataAsyncService metadataAsyncService;

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT10M")
    @Transactional(readOnly = true)
    public void retryMissingMetadata() {
        LocalDateTime now = LocalDateTime.now();
        // 방금 등록된 상품은 첫 시도가 진행 중일 수 있어 2분 뒤부터
        List<Product> targets = productRepository
                .findTop20ByMetadataIsNullAndDeletedAtIsNullAndCreatedAtBetweenOrderByIdAsc(now.minusDays(7), now.minusMinutes(2));
        if (targets.isEmpty()) {
            return;
        }
        log.info("[Metadata] 비어 있는 메타데이터 재시도 {}건", targets.size());
        for (Product p : targets) {
            List<String> imageUrls = p.getImages() == null ? List.of()
                    : p.getImages().stream().map(ProductImage::getImageUrl).toList();
            metadataAsyncService.generateAndApply(p.getId(), p.getTitle(), p.getDescription(),
                    p.getPrice(), p.getCategoryCode(), p.getRegionName(), imageUrls);
        }
    }
}
