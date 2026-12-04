package com.afs.module.rag.search;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * CacheKeyBuilder.normalizeQuery 边界断言。
 *
 * 覆盖：全角/半角空白混合、标点符号移除、英文大小写归一化、null 等价空串、
 * 多组语义等价输入归一化后生成相同 key 片段。
 */
class CacheKeyBuilderTest {

    @Test
    void nullQueryReturnsEmptyString() {
        assertEquals("", CacheKeyBuilder.normalizeQuery(null));
    }

    @Test
    void trimsLeadingAndTrailingWhitespace() {
        assertEquals("hello", CacheKeyBuilder.normalizeQuery("  hello  "));
        assertEquals("hello", CacheKeyBuilder.normalizeQuery("\thello\n"));
    }

    @Test
    void compactsAllWhitespaceIncludingFullWidth() {
        // 半角空格、全角空格 \u3000、制表符、换行、换页 全部压缩为单个半角空格
        // 注意：主代码正则 [\s\u3000]+ 不覆盖不间断空格 \u00A0，测试输入避免
        String input = "欺诈\u3000\thello world";
        String result = CacheKeyBuilder.normalizeQuery(input);
        assertEquals("欺诈 hello world", result);
    }

    @Test
    void stripsAllPunctuationAndSymbols() {
        // \p{P} 标点 + \p{S} 符号全部移除，只保留中英文和数字
        String input = "诈骗！@#￥%……&*（）【】「」、《》？；：\"'，。～…—";
        String result = CacheKeyBuilder.normalizeQuery(input);
        assertEquals("诈骗", result);
    }

    @Test
    void convertsEnglishToLowerCase() {
        assertEquals("fraud case", CacheKeyBuilder.normalizeQuery("FRAUD Case"));
        assertEquals("abc123def", CacheKeyBuilder.normalizeQuery("AbC123DeF"));
    }

    @Test
    void semanticallyEquivalentQueriesCollapseToSameKey() {
        // 主代码只压缩空白不移除，标点移除后两侧字直接相连，
        // 不同输入形式归一化后应完全相等。断言各组内两输入等价。

        // 首尾空白 + 全半角空格混用 → 压缩成相同的 "防范 电信 诈骗"
        assertEquals(
                CacheKeyBuilder.normalizeQuery("  防范\u3000电信 诈骗  "),
                CacheKeyBuilder.normalizeQuery("防范  电信   诈骗")
        );

        // 尾部加标点不影响核心
        assertEquals(
                CacheKeyBuilder.normalizeQuery("防范电信诈骗"),
                CacheKeyBuilder.normalizeQuery("防范电信诈骗！")
        );

        // 不同标点分隔符被移除后都连成 "防范电信诈骗"
        assertEquals(
                CacheKeyBuilder.normalizeQuery("防范，电信！诈骗"),
                CacheKeyBuilder.normalizeQuery("防范！电信，诈骗")
        );
    }

    @Test
    void mixedWhitespaceAndPunctuationTogether() {
        // \u3000 被空白压缩，！@# 被标点移除，\t 压缩为空格，小写归一化
        // Case 和 123 之间的 \t 属于空白，压缩为空格，所以结果中有空格
        String input = "  FRAUD\u3000Case！@#\t123  ";
        String result = CacheKeyBuilder.normalizeQuery(input);
        assertEquals("fraud case 123", result);
    }
}
