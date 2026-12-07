package com.twotwo.ssadagu.global.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Configuration
public class AppConfig {

    /**
     * 외부 호출(SSAFY 금융망, LLM)에 쓰는 RestTemplate.
     * 기본 RestTemplate은 타임아웃이 없어 상대 서버가 멈추면 요청 스레드가 무한정 기다린다.
     * 연결 3초, 응답 30초(LLM 이미지 분석이 길 때를 감안)로 제한한다.
     */
    @Bean
    public RestTemplate restTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(30));
        return new RestTemplate(factory);
    }

    /**
     * ObjectMapper Bean 설정
     * JavaTimeModule을 등록하여 LocalDateTime 직렬화를 지원합니다.
     */
    @Bean
    public ObjectMapper objectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        return mapper;
    }
}
