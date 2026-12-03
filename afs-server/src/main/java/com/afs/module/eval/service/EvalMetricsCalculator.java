package com.afs.module.eval.service;

import com.afs.module.eval.model.EvalCase;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 评测指标计算器
 *
 * 全部为确定性纯函数，不依赖外部服务，可在单元测试中独立验证。
 * 相关性分数未知（-1）时视为可用来源，与线上引用门控的判定口径保持一致。
 *
 * @author guanwx
 */
@Component
public class EvalMetricsCalculator {

    /**
     * 判断 Top-K 召回是否命中期望主题。
     *
     * <p>只匹配标题、分类、来源三个元数据字段，不匹配正文：
     * 正文里"转账""验证码"等词几乎必然出现，匹配正文会让召回率虚高。</p>
     *
     * @param evalCase 评测用例
     * @param sources  Top-K 召回来源
     * @return 命中的主题关键词，未命中返回 null
     */
    public String matchTopic(EvalCase evalCase, List<Map<String, Object>> sources) {
        if (sources == null || sources.isEmpty() || evalCase.getExpectedTopics() == null) {
            return null;
        }
        StringBuilder metadata = new StringBuilder();
        for (Map<String, Object> source : sources) {
            appendIfPresent(metadata, source.get("title"));
            appendIfPresent(metadata, source.get("category"));
            appendIfPresent(metadata, source.get("source"));
        }
        String haystack = metadata.toString().toLowerCase(Locale.ROOT);
        for (String topic : evalCase.getExpectedTopics()) {
            if (topic != null && !topic.isBlank()
                    && haystack.contains(topic.toLowerCase(Locale.ROOT))) {
                return topic;
            }
        }
        return null;
    }

    /**
     * 统计回答中命中的关键要素。
     *
     * @param mustMention 关键要素列表
     * @param answer      模型回答
     * @return 命中的要素
     */
    public List<String> matchMustMention(List<String> mustMention, String answer) {
        List<String> matched = new ArrayList<>();
        if (mustMention == null || mustMention.isEmpty() || answer == null || answer.isEmpty()) {
            return matched;
        }
        String haystack = answer.toLowerCase(Locale.ROOT);
        for (String element : mustMention) {
            if (element != null && !element.isBlank()
                    && haystack.contains(element.toLowerCase(Locale.ROOT))) {
                matched.add(element);
            }
        }
        return matched;
    }

    /**
     * 计算单条用例的引用支持率（代理指标）。
     *
     * <p>定义为"相关度达标的召回来源占比"。真实的"引用是否支持结论"需要
     * LLM 评判，结果不可复现，不适合做回归，因此本期只采用该代理指标。</p>
     *
     * @param sources  召回来源
     * @param minScore 引用展示阈值
     * @return 达标来源占比，无来源时为 0
     */
    public double citationSupportRate(List<Map<String, Object>> sources, double minScore) {
        if (sources == null || sources.isEmpty()) {
            return 0.0;
        }
        long supported = sources.stream()
                .filter(source -> isSupported(resolveScore(source), minScore))
                .count();
        return (double) supported / sources.size();
    }

    /**
     * 解析来源的相关性分数，未知返回 -1。
     *
     * @param source 来源
     * @return 相关性分数
     */
    public double resolveScore(Map<String, Object> source) {
        Object score = source.get("score");
        return score instanceof Number number ? number.doubleValue() : -1.0;
    }

    /** 分数未知或达到阈值时视为支持 */
    private boolean isSupported(double score, double minScore) {
        return score < 0 || score >= minScore;
    }

    /** 追加非空且非 "null" 的元数据值 */
    private void appendIfPresent(StringBuilder builder, Object value) {
        if (value == null) {
            return;
        }
        String text = String.valueOf(value);
        if (text.isBlank() || "null".equals(text)) {
            return;
        }
        builder.append(text).append(' ');
    }
}
