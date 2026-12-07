package com.twotwo.ssadagu.domain.product.service;

import com.twotwo.ssadagu.domain.product.dto.SearchFilterDto;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 크기와 유효 시간이 정해진 간단한 LRU 캐시 (서버 메모리).
 * 서버가 한 대라 Redis 없이 충분하다. 여러 대로 늘리면 Redis로 옮긴다.
 */
class SearchFilterCache {

    private record Entry(SearchFilterDto value, Instant expiresAt) {
    }

    private final int maxSize;
    private final Duration ttl;
    private final Clock clock;
    private final LinkedHashMap<String, Entry> map;

    SearchFilterCache(int maxSize, Duration ttl) {
        this(maxSize, ttl, Clock.systemUTC());
    }

    SearchFilterCache(int maxSize, Duration ttl, Clock clock) {
        this.maxSize = maxSize;
        this.ttl = ttl;
        this.clock = clock;
        this.map = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > SearchFilterCache.this.maxSize;
            }
        };
    }

    synchronized SearchFilterDto get(String key) {
        Entry e = map.get(key);
        if (e == null) {
            return null;
        }
        if (clock.instant().isAfter(e.expiresAt())) {
            map.remove(key);
            return null;
        }
        return e.value();
    }

    synchronized void put(String key, SearchFilterDto value) {
        map.put(key, new Entry(value, clock.instant().plus(ttl)));
    }

    synchronized int size() {
        return map.size();
    }
}
