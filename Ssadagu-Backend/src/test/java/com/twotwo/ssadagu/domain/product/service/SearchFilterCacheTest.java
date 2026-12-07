package com.twotwo.ssadagu.domain.product.service;

import com.twotwo.ssadagu.domain.product.dto.SearchFilterDto;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SearchFilterCacheTest {

    /** 테스트에서 시간을 움직일 수 있는 시계 */
    private static class MovableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }

    @Test
    void expiresAfterTtl() {
        MovableClock clock = new MovableClock();
        SearchFilterCache cache = new SearchFilterCache(10, Duration.ofHours(1), clock);
        SearchFilterDto f = SearchFilterDto.empty();
        cache.put("맥북", f);
        assertThat(cache.get("맥북")).isSameAs(f);

        clock.now.set(clock.now.get().plus(Duration.ofMinutes(61)));
        assertThat(cache.get("맥북")).isNull();
    }

    @Test
    void evictsLeastRecentlyUsed() {
        SearchFilterCache cache = new SearchFilterCache(2, Duration.ofHours(1));
        cache.put("a", SearchFilterDto.empty());
        cache.put("b", SearchFilterDto.empty());
        cache.get("a");
        cache.put("c", SearchFilterDto.empty());
        assertThat(cache.get("b")).isNull();
        assertThat(cache.get("a")).isNotNull();
        assertThat(cache.size()).isEqualTo(2);
    }
}
