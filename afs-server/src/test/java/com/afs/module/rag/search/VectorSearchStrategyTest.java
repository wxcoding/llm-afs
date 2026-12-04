package com.afs.module.rag.search;

import com.afs.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class VectorSearchStrategyTest {

    @Test
    void appliesAllFiltersIncludingCaseTypeMapping() {
        VectorStore vectorStore = mock(VectorStore.class);
        VectorSearchStrategy strategy = new VectorSearchStrategy(vectorStore);

        strategy.search("诈骗", Map.of("dbId", 12, "caseType", "网购诈骗"), 5);

        var request = org.mockito.ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(request.capture());
        Filter.Expression expression = request.getValue().getFilterExpression();
        assertNotNull(expression);
        String exprText = expression.toString();
        // dbId 字段直接透传
        assertTrue(exprText.contains("dbId"), "filter expression 应包含 dbId 字段，实际: " + exprText);
        // caseType 展开为 type="scamcase" + category=值
        assertTrue(exprText.contains("type"), "caseType 展开应包含 type 字段，实际: " + exprText);
        assertTrue(exprText.contains("scamcase"), "caseType 展开应包含 scamcase 类型值，实际: " + exprText);
        assertTrue(exprText.contains("category"), "caseType 展开应包含 category 字段，实际: " + exprText);
        assertTrue(exprText.contains("网购诈骗"), "caseType 展开应包含原始值，实际: " + exprText);
    }

    @Test
    void rejectsInvalidFiltersAndTopK() {
        VectorSearchStrategy strategy = new VectorSearchStrategy(mock(VectorStore.class));

        assertThrows(BusinessException.class,
                () -> strategy.search("诈骗", Map.of("unknown", "value"), 5));
        assertThrows(BusinessException.class,
                () -> strategy.search("诈骗", Map.of(), 0));
    }
}
