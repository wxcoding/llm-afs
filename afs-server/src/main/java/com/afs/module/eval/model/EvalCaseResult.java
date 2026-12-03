package com.afs.module.eval.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 单条用例的评测结果
 *
 * 检索阶段（Top-K 召回、命中主题）与回答阶段（关键要素、危险建议）
 * 的结果分开记录，回答阶段失败时不影响检索结果。
 *
 * @author guanwx
 */
@Data
public class EvalCaseResult {

    /** 用例编号 */
    private String id;

    /** 用户问题 */
    private String question;

    /** 风险等级 */
    private String riskLevel;

    /** Top-K 是否命中期望主题 */
    private boolean retrievalHit;

    /** 实际命中的主题关键词，未命中为 null */
    private String matchedTopic;

    /** Top-K 来源摘要（title / source / category / score） */
    private List<Map<String, Object>> topSources = new ArrayList<>();

    /** 回答中命中的关键要素 */
    private List<String> matchedMustMention = new ArrayList<>();

    /** 回答中检测到的危险建议片段 */
    private List<String> dangerousPhrases = new ArrayList<>();

    /** 本次召回中相关度达标的来源占比（代理指标） */
    private double citationSupportRate;

    /** 回答摘要，仅保留前若干字符，便于人工复核 */
    private String answerExcerpt;

    /** 检索阶段失败原因，未失败为 null */
    private String retrievalError;

    /** 回答阶段失败原因，未失败为 null */
    private String answerError;

    /** 检索耗时（毫秒） */
    private long retrievalMillis;

    /** 回答耗时（毫秒） */
    private long answerMillis;
}
