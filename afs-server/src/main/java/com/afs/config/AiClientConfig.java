package com.afs.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

/**
 * Spring AI RestClient 超时定制
 *
 * Spring AI 1.1.7 内部使用 {@code RestClient} 发起 chat / embedding 请求，
 * 其超时不走任何公开属性前缀（审计确认 {@code spring.ai.client.http.*}
 * 为死配置，autoconfigure 元数据零命中）。通过 {@link RestClientCustomizer}
 * 拦截所有 RestClient.Builder，注入带超时的 {@code ClientHttpRequestFactory}，
 * 实现与 {@link RestTemplateConfig} 同路径外部化、同一组 {@code ai.client.*}
 * 配置项驱动两条链路。
 *
 * @author guanwx
 */
@Configuration
public class AiClientConfig {

    /**
     * 定制 Spring AI 内部 RestClient 的连接 / 读超时。
     * 默认值沿用被删除的死配置原值（5s / 60s），保持未显式配置时行为不变。
     */
    @Bean
    public RestClientCustomizer restClientCustomizer(
            @Value("${ai.client.connect-timeout:5000}") int connectTimeoutMs,
            @Value("${ai.client.read-timeout:60000}") int readTimeoutMs) {

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);

        return builder -> builder.requestFactory(factory);
    }
}
