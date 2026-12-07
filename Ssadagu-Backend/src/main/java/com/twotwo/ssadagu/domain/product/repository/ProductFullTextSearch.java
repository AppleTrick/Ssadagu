package com.twotwo.ssadagu.domain.product.repository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * MySQL FULLTEXT(ngram) 검색.
 *
 * 왜 필요한가: AI 검색은 검색어마다 LLM으로 필터를 만든다. LLM이 실패하면(키 없음, 429, 타임아웃)
 * 예전에는 "문장 통째로 LIKE"가 돼 대부분 0건이었고, LLM이 성공해도 조건 하나만 어긋나면 0건이었다.
 * 같은 데이터로 재 보니 문장 LIKE는 1위 정답 23%, FULLTEXT ngram은 52%였다 (ssadagu-work/02-search.md).
 * 그래서 LLM 필터 결과가 비었을 때 이 검색으로 관련도 순 결과를 보여 준다.
 *
 * 인덱스: 기동 때 없으면 만든다 (ddl-auto는 FULLTEXT 인덱스를 만들지 않는다).
 * MySQL이 아니거나 만들 수 없으면 꺼진 상태로 두고, 호출하는 쪽이 LIKE 검색으로 대신한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProductFullTextSearch {

    static final String INDEX_NAME = "ft_products_search";
    static final String COLUMNS = "title, description, metadata_brand, metadata_product_name, metadata_model_name, metadata_search_aliases";

    private final JdbcTemplate jdbcTemplate;

    @Value("${app.search.fulltext.auto-create:true}")
    private boolean autoCreate;

    private volatile boolean available = false;

    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndex() {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.STATISTICS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'products' AND INDEX_NAME = ?",
                    Integer.class, INDEX_NAME);
            if (count != null && count > 0) {
                available = true;
                return;
            }
            if (!autoCreate) {
                log.warn("[Search] FULLTEXT 인덱스가 없고 자동 생성이 꺼져 있습니다. LIKE 검색으로 대신합니다.");
                return;
            }
            log.info("[Search] FULLTEXT 인덱스 생성 시작 ({})", INDEX_NAME);
            jdbcTemplate.execute("ALTER TABLE products ADD FULLTEXT INDEX " + INDEX_NAME
                    + " (" + COLUMNS + ") WITH PARSER ngram");
            available = true;
            log.info("[Search] FULLTEXT 인덱스 생성 완료");
        } catch (Exception e) {
            available = false;
            log.warn("[Search] FULLTEXT 인덱스를 쓸 수 없습니다. LIKE 검색으로 대신합니다: {}", e.getMessage());
        }
    }

    public boolean isAvailable() {
        return available;
    }

    /**
     * 관련도 순 상품 id. 제목에 검색어가 통째로 들어간 상품을 먼저 둔다.
     * 사용자 입력은 바인딩 파라미터로만 넘긴다.
     */
    public List<Long> search(String text, String regionName, Long minPrice, Long maxPrice, int offset, int limit) {
        StringBuilder sql = new StringBuilder()
                .append("SELECT product_id FROM products ")
                .append("WHERE status <> 'DELETED' AND deleted_at IS NULL ")
                .append("AND MATCH(").append(COLUMNS).append(") AGAINST (? IN NATURAL LANGUAGE MODE) ");
        List<Object> args = new ArrayList<>();
        args.add(text);
        if (regionName != null && !regionName.isBlank()) {
            sql.append("AND region_name = ? ");
            args.add(regionName);
        }
        if (minPrice != null) {
            sql.append("AND price >= ? ");
            args.add(minPrice);
        }
        if (maxPrice != null) {
            sql.append("AND price <= ? ");
            args.add(maxPrice);
        }
        sql.append("ORDER BY (LOCATE(?, title) > 0) DESC, MATCH(").append(COLUMNS)
                .append(") AGAINST (? IN NATURAL LANGUAGE MODE) DESC, product_id DESC LIMIT ? OFFSET ?");
        args.add(text);
        args.add(text);
        args.add(limit);
        args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), Long.class, args.toArray());
    }
}
