package com.afs.module.agent.tool;

import com.afs.module.knowledge.service.KnowledgeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 风险研判工具单元测试
 */
@ExtendWith(MockitoExtension.class)
class RiskAnalysisToolsTest {

    @Mock
    private KnowledgeService knowledgeService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private RiskAnalysisTools tools;

    @BeforeEach
    void setUp() {
        tools = new RiskAnalysisTools(knowledgeService, objectMapper);
    }

    @Test
    void assessRiskReturnsHighLevelForTypicalScamScript() throws Exception {
        JsonNode result = objectMapper.readTree(
                tools.assessRisk("您的账户涉嫌洗钱，请将资金转入安全账户，并把验证码告诉我"));

        assertEquals("HIGH", result.get("level").asText());
        assertTrue(result.get("score").asInt() >= 60);
        assertTrue(result.get("signals").size() >= 2);
    }

    @Test
    void assessRiskReturnsLowLevelWhenNoSignalMatched() throws Exception {
        JsonNode result = objectMapper.readTree(tools.assessRisk("明天上午开会，记得带电脑"));

        assertEquals("LOW", result.get("level").asText());
        assertEquals(0, result.get("score").asInt());
        assertEquals(0, result.get("signals").size());
    }

    @Test
    void searchKnowledgeTruncatesLongContent() throws Exception {
        String longContent = "防骗知识".repeat(100);
        when(knowledgeService.semanticSearch("刷单", 5, "knowledge", null))
                .thenReturn(List.of(Map.of(
                        "title", "刷单返利",
                        "content", longContent,
                        "type", "knowledge",
                        "category", "防范技巧",
                        "score", 0.91)));

        JsonNode result = objectMapper.readTree(tools.searchKnowledge("刷单"));

        assertEquals(1, result.size());
        assertEquals("刷单返利", result.get(0).get("title").asText());
        assertTrue(result.get(0).get("content").asText().endsWith("..."));
    }

    @Test
    void searchScamCaseIgnoresUnknownCaseType() {
        when(knowledgeService.semanticSearch("安全账户", 5, "scamcase", null))
                .thenReturn(List.of(Map.of("title", "冒充公检法案例", "content", "案例经过")));

        tools.searchScamCase("安全账户", "洗钱诈骗");

        verify(knowledgeService).semanticSearch("安全账户", 5, "scamcase", null);
    }

    @Test
    void reportGuideContainsRequiredSections() {
        String guide = tools.getReportGuide();

        assertTrue(guide.contains("结论"));
        assertTrue(guide.contains("处置建议"));
        assertTrue(guide.contains("相似案例"));
    }
}
