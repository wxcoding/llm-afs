package com.afs.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * RestTemplate 配置类
 *
 * 提供带超时控制的 RestTemplate Bean，用于调用外部 HTTP API（如 ReRank 服务）。
 * 超时值读取 {@code ai.client.connect-timeout} / {@code ai.client.read-timeout}，
 * 与 AiClientConfig 中 RestClientCustomizer 共用同一组外部化配置，默认保留
 * 原先硬编码的 5s / 2s 以保持行为不变。
 *
 * @author guanwx
 */
@Configuration
public class RestTemplateConfig {

    /**
     * 配置外部 ReRank API 的连接和读取超时，避免请求无限期占用处理线程。
     */
    @Bean
    public RestTemplate restTemplate(
            RestTemplateBuilder builder,
            @Value("${ai.client.connect-timeout:5000}") int connectTimeoutMs,
            @Value("${ai.client.read-timeout:2000}") int readTimeoutMs) {
        return builder
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                // 重排正常耗时 1s 内，读超时压到 2s：接口抖动时尽快失败并回退原始召回顺序
                .readTimeout(Duration.ofMillis(readTimeoutMs))
                .build();
    }
}
