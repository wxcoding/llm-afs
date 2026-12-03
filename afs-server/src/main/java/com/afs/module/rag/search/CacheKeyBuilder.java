package com.afs.module.rag.search;

import lombok.experimental.UtilityClass;

import java.util.Locale;

/**
 * 缓存 key 构建工具类。
 *
 * <p>负责将用户原始查询归一化为稳定的缓存 key 片段，避免空格、标点、全半角差异
 * 导致语义相同的查询被误判为不同 key，降低缓存命中率。</p>
 *
 * @author guanwx
 */
@UtilityClass
public class CacheKeyBuilder {

    /**
     * 归一化用户查询：统一空白、去除标点、英文转小写，生成稳定的缓存 key 片段。
     *
     * <p>处理顺序：</p>
     * <ol>
     *   <li>trim 首尾空白</li>
     *   <li>连续空白（含全角空格、制表符、换行）统一为单个半角空格</li>
     *   <li>移除所有标点和符号，仅保留中文、英文字母、数字和空白</li>
     *   <li>英文统一转小写</li>
     * </ol>
     *
     * <p>最终返回值作为缓存 key 的核心组成，保证语义相同的查询命中同一缓存条目。</p>
     *
     * @param query 用户原始查询文本
     * @return 归一化后的查询文本；null 时返回空串
     */
    public static String normalizeQuery(String query) {
        if (query == null) {
            return "";
        }
        // trim 首尾空白
        String normalized = query.trim();
        // 连续空白（半角空格、全角空格 \u3000、制表符、换行等）→ 单个半角空格
        normalized = normalized.replaceAll("[\\s\\u3000]+", " ");
        // 移除所有标点和符号，只保留中文、英文、数字、空白
        normalized = normalized.replaceAll("[\\p{P}\\p{S}]+", "");
        // 英文转小写（中文无大小写，无影响）
        normalized = normalized.toLowerCase(Locale.ROOT);
        return normalized;
    }
}
