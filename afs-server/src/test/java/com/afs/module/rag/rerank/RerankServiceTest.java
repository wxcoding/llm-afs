package com.afs.module.rag.rerank;

import com.afs.metrics.RagMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class RerankServiceTest {

    private RestTemplate restTemplate;
    private RagMetrics ragMetrics;
    private RerankService service;

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        ragMetrics = new RagMetrics(new SimpleMeterRegistry());
        service = new RerankService(restTemplate, ragMetrics);
        // dashscope 端点未在构造器注入，所有用例需预设以避免 exchange 第一个参数为 null
        ReflectionTestUtils.setField(service, "dashScopeEndpoint",
                "https://dashscope.example.com/api");
        ReflectionTestUtils.setField(service, "dashScopeModel", "test-model");
    }

    private List<Document> sampleCandidates() {
        return List.of(
                Document.builder().id("first").text("unrelated").build(),
                Document.builder().id("second").text("query").build(),
                Document.builder().id("third").text("also related").build()
        );
    }

    @Test
    void missingProviderCredentialsPreserveCandidatesWithoutMockReranking() {
        ReflectionTestUtils.setField(service, "rerankEnabled", true);
        ReflectionTestUtils.setField(service, "rerankProvider", "jina");
        ReflectionTestUtils.setField(service, "jinaApiKey", "");
        ReflectionTestUtils.setField(service, "rerankTopN", 1);

        List<Document> results = service.rerank("query", sampleCandidates());

        assertEquals(sampleCandidates(), results);
        verify(restTemplate, never()).exchange(any(), any(), any(), any(ParameterizedTypeReference.class));
    }

    @Test
    void unknownProviderPreservesCandidatesInsteadOfFallingBackToMock() {
        ReflectionTestUtils.setField(service, "rerankEnabled", true);
        ReflectionTestUtils.setField(service, "rerankProvider", "unknown");
        ReflectionTestUtils.setField(service, "rerankTopN", 1);

        List<Document> results = service.rerank("query", sampleCandidates());

        assertEquals(sampleCandidates(), results);
        verify(restTemplate, never()).exchange(any(), any(), any(), any(ParameterizedTypeReference.class));
    }

    @Test
    void rerankTopNZeroThrowsIllegalArgumentException() {
        ReflectionTestUtils.setField(service, "rerankEnabled", true);
        ReflectionTestUtils.setField(service, "rerankProvider", "dashscope");
        ReflectionTestUtils.setField(service, "dashScopeApiKey", "sk-test");
        ReflectionTestUtils.setField(service, "rerankTopN", 0);

        assertThrows(IllegalArgumentException.class, () -> service.rerank("诈骗", sampleCandidates()));

        ReflectionTestUtils.setField(service, "rerankTopN", -1);
        assertThrows(IllegalArgumentException.class, () -> service.rerank("诈骗", sampleCandidates()));
    }

    @Test
    void dashscopeSuccessfullyParsesResponseAndReordersByRelevance() {
        ReflectionTestUtils.setField(service, "rerankEnabled", true);
        ReflectionTestUtils.setField(service, "rerankProvider", "dashscope");
        ReflectionTestUtils.setField(service, "dashScopeApiKey", "sk-test");
        ReflectionTestUtils.setField(service, "rerankTopN", 2);

        // mock dashscope 响应：index=1 的文档相关性最高（0.93），index=0 次之（0.85）
        List<Map<String, Object>> results = List.of(
                Map.of("index", 1, "relevance_score", 0.93),
                Map.of("index", 0, "relevance_score", 0.85)
        );
        Map<String, Object> output = new HashMap<>();
        output.put("results", results);
        Map<String, Object> body = new HashMap<>();
        body.put("output", output);
        ResponseEntity<Map<String, Object>> response = ResponseEntity.ok(body);

        when(restTemplate.exchange(
                any(String.class),
                any(),
                any(),
                any(ParameterizedTypeReference.class)
        )).thenReturn(response);

        List<Document> candidates = sampleCandidates();
        List<Document> reranked = service.rerank("query", candidates);

        // topN=2，返回 2 条，按响应给出的 index 顺序排列
        assertEquals(2, reranked.size());
        assertEquals("second", reranked.get(0).getId());
        assertEquals("first", reranked.get(1).getId());
        // relevance_score 写入 metadata
        assertEquals(0.93, reranked.get(0).getMetadata().get("relevanceScore"));
        assertEquals(0.85, reranked.get(1).getMetadata().get("relevanceScore"));
    }

    @Test
    void dashscopeExceptionFallsBackToOriginalOrderAndTriggersCircuitBreaker() {
        ReflectionTestUtils.setField(service, "rerankEnabled", true);
        ReflectionTestUtils.setField(service, "rerankProvider", "dashscope");
        ReflectionTestUtils.setField(service, "dashScopeApiKey", "sk-test");
        ReflectionTestUtils.setField(service, "rerankTopN", 2);
        ReflectionTestUtils.setField(service, "circuitBreakerSeconds", 60L);

        when(restTemplate.exchange(
                any(String.class),
                any(),
                any(),
                any(ParameterizedTypeReference.class)
        )).thenThrow(new RestClientException("connection refused"));

        List<Document> candidates = sampleCandidates();

        // 第一次调用：REST 异常 → 回退原序 + 熔断开启
        List<Document> first = service.rerank("query", candidates);
        assertEquals(candidates, first);

        // 第二次调用：熔断期内直接返回原序，不再发 HTTP 请求
        List<Document> second = service.rerank("query", candidates);
        assertEquals(candidates, second);

        verify(restTemplate, times(1)).exchange(
                any(String.class), any(), any(), any(ParameterizedTypeReference.class));
    }
}
